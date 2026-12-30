/**  surfer2 -- a straight skeleton implementation
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
#include "surfer_c.h"

#include "BGLGraph.h"
#include "SkeletonStructure.h"

#include "gtest/gtest.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <limits>
#include <memory>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

extern "C" int c_api_from_c(void);

namespace {

struct Free {
  void operator()(surfer_result* r) const { surfer_result_free(r); }
};
using Result = std::unique_ptr<surfer_result, Free>;

struct Input {
  std::vector<double> vertices;
  std::vector<uint32_t> edges;
  std::vector<double> weights;

  surfer_status compute(Result& result, int component = -1, const std::vector<double>& offsets = {}) const {
    surfer_result* r = nullptr;
    const surfer_status status = surfer_compute(
      vertices.data(), vertices.size() / 2,
      edges.data(), edges.size() / 2,
      weights.empty() ? nullptr : weights.data(),
      component, offsets.data(), offsets.size(), &r);
    result.reset(r);
    return status;
  }

  surfer_status status() const {
    Result r;
    const surfer_status s = compute(r);
    EXPECT_EQ(s == SURFER_OK, r != nullptr);
    EXPECT_EQ(s == SURFER_OK, std::string(surfer_last_error()).empty());
    return s;
  }
};

Input square() {
  return { {0,0, 2,0, 2,2, 0,2}, {0,1, 1,2, 2,3, 3,0}, {} };
}

bool has_vertex(const surfer_result* r, double x, double y, double t) {
  const double* v = surfer_result_vertices(r);
  for (size_t i=0; i<surfer_result_num_vertices(r); ++i) {
    if (std::abs(v[3*i] - x) + std::abs(v[3*i+1] - y) + std::abs(v[3*i+2] - t) < 1e-9) return true;
  }
  return false;
}

using Face = std::vector<uint32_t>;

/** Faces are cyclic, so make them comparable. */
Face normalized(const Face& f) {
  Face best = f;
  Face rotated = f;
  for (size_t i=1; i<f.size(); ++i) {
    std::rotate(rotated.begin(), rotated.begin()+1, rotated.end());
    best = (std::min)(best, rotated);
  }
  return best;
}

/** The exact value of a double, in decimal. */
std::string exact_decimal(double d) {
  std::vector<char> buf(1500);
  std::snprintf(buf.data(), buf.size(), "%.1100f", d);
  std::string s(buf.data());
  s.erase(s.find_last_not_of('0') + 1);
  if (s.back() == '.') s += '0';
  return s;
}

std::vector<std::string> input_files;

} // namespace

TEST(CApiTest, Version) {
  EXPECT_FALSE(std::string(surfer_version()).empty());
}

TEST(CApiTest, UsableFromC) {
  EXPECT_EQ(c_api_from_c(), 0);
}

TEST(CApiTest, Square) {
  Result r;
  ASSERT_EQ(square().compute(r, -1, {0.5, 1.5}), SURFER_OK) << surfer_last_error();
  EXPECT_TRUE(has_vertex(r.get(), 1, 1, 1));
  ASSERT_EQ(surfer_result_num_vertices(r.get()), 5u);
  ASSERT_EQ(surfer_result_num_faces(r.get()), 8u);

  /* Each edge has a triangle on the inside and an unbounded face on the outside. */
  std::vector<int> bounded(4), unbounded(4);
  const uint32_t* offsets = surfer_result_face_offsets(r.get());
  EXPECT_EQ(offsets[0], 0u);
  for (size_t f=0; f<8; ++f) {
    const uint32_t e = surfer_result_face_edges(r.get())[f];
    ASSERT_LT(e, 4u);
    const bool u = surfer_result_face_unbounded(r.get())[f];
    ++(u ? unbounded : bounded)[e];
    EXPECT_EQ(offsets[f+1] - offsets[f], u ? 2u : 3u);
  }
  EXPECT_EQ(bounded, std::vector<int>(4, 1));
  EXPECT_EQ(unbounded, std::vector<int>(4, 1));

  /* At 0.5 there is a square on either side; at 1.5 only the outer one is left. */
  ASSERT_EQ(surfer_result_num_offsets(r.get()), 2u);
  const std::vector<size_t> num = { 8, 4 };
  const std::vector<double> length = { 4*1. + 4*3., 4*5. };
  for (size_t i=0; i<2; ++i) {
    ASSERT_EQ(surfer_result_num_offset_segments(r.get(), i), num[i]);
    const double* s = surfer_result_offset_segments(r.get(), i);
    double sum = 0;
    for (size_t j=0; j<num[i]; ++j, s+=4) sum += std::hypot(s[2]-s[0], s[3]-s[1]);
    EXPECT_NEAR(sum, length[i], 1e-9);
  }
  EXPECT_EQ(surfer_result_num_offset_segments(r.get(), 2), 0u);
  EXPECT_EQ(surfer_result_offset_segments(r.get(), 2), nullptr);
}

TEST(CApiTest, SquareComponents) {
  Result left, right;
  ASSERT_EQ(square().compute(left, 0), SURFER_OK) << surfer_last_error();
  ASSERT_EQ(square().compute(right, 1), SURFER_OK) << surfer_last_error();
  EXPECT_EQ(surfer_result_num_faces(left.get()), 4u);
  EXPECT_EQ(surfer_result_num_faces(right.get()), 4u);
  for (const Result* r : { &left, &right }) {
    std::vector<uint32_t> edges(surfer_result_face_edges(r->get()), surfer_result_face_edges(r->get()) + 4);
    std::sort(edges.begin(), edges.end());
    EXPECT_EQ(edges, (std::vector<uint32_t>{0, 1, 2, 3}));
  }
  /* Only one of them is the inside. */
  EXPECT_NE(has_vertex(left.get(), 1, 1, 1), has_vertex(right.get(), 1, 1, 1));
}

TEST(CApiTest, Weights) {
  Input in = square();
  in.weights = {3, 1, 1, 1};
  Result r;
  ASSERT_EQ(in.compute(r), SURFER_OK) << surfer_last_error();
  EXPECT_FALSE(has_vertex(r.get(), 1, 1, 1));
}

TEST(CApiTest, RejectsBadArguments) {
  Input in;
  EXPECT_EQ(in.status(), SURFER_ERROR_ARGUMENT);

  in = square(); in.vertices[3] = std::numeric_limits<double>::quiet_NaN();
  EXPECT_EQ(in.status(), SURFER_ERROR_ARGUMENT);
  in = square(); in.edges[0] = 4;
  EXPECT_EQ(in.status(), SURFER_ERROR_ARGUMENT);
  in = square(); in.edges[0] = 1;
  EXPECT_EQ(in.status(), SURFER_ERROR_ARGUMENT);
  in = square(); in.edges.insert(in.edges.end(), {1, 0});
  EXPECT_EQ(in.status(), SURFER_ERROR_ARGUMENT);
  in = square(); in.vertices.insert(in.vertices.end(), {5, 5});
  EXPECT_EQ(in.status(), SURFER_ERROR_ARGUMENT);
  in = square(); in.weights = {1, 1, 0, 1};
  EXPECT_EQ(in.status(), SURFER_ERROR_ARGUMENT);

  Result r;
  EXPECT_EQ(square().compute(r, -2), SURFER_ERROR_ARGUMENT);
  EXPECT_EQ(square().compute(r, -1, {-1.}), SURFER_ERROR_ARGUMENT);
  in = square();
  EXPECT_EQ(surfer_compute(in.vertices.data(), 4, in.edges.data(), 4, nullptr, -1, nullptr, 0, nullptr), SURFER_ERROR_ARGUMENT);
  surfer_result_free(nullptr);
}

TEST(CApiTest, RejectsBadInputAndRecovers) {
  const std::vector<Input> bad = {
    { {0,0, 2,2, 2,0, 0,2}, {0,1, 2,3}, {} },               // edges cross
    { {0,0, 2,0, 2,2, 1,0}, {0,1, 1,2, 2,0, 3,2}, {} },     // a vertex is on another edge
    { {0,0, 2,0, 2,2, 1,0}, {1,2, 2,0, 3,2, 0,1}, {} },     // the same, but not on the first edge
    { {0,0, 2,0, 2,2, 0,0}, {0,1, 1,2, 2,3}, {} },          // two vertices at the same location
    { {0,0, 1,0, 2,0}, {0,1, 1,2}, {} },                    // everything is on one line
  };
  for (const Input& in : bad) {
    EXPECT_EQ(in.status(), SURFER_ERROR_INPUT) << surfer_last_error();
    /* An error must not affect later calls. */
    EXPECT_EQ(square().status(), SURFER_OK) << surfer_last_error();
  }
  Result r;
  EXPECT_EQ(square().compute(r, 7), SURFER_ERROR_INPUT);
}

TEST(CApiTest, Threads) {
  /* Results are made on short-lived threads, and used and freed on this one. */
  for (int round=0; round<5; ++round) {
    std::vector<Result> results(8);
    std::vector<surfer_status> status(results.size(), SURFER_ERROR_INTERNAL);
    std::vector<std::thread> threads;
    for (size_t i=0; i<results.size(); ++i) {
      threads.emplace_back([&, i] {
        /* Make some of them fail, so that errors on one thread meet successes on others. */
        Input in = square();
        if (i % 4 == 3) in.edges[0] = 99;
        status[i] = in.compute(results[i]);
      });
    }
    for (auto& t : threads) t.join();
    for (size_t i=0; i<results.size(); ++i) {
      if (i % 4 == 3) {
        EXPECT_EQ(status[i], SURFER_ERROR_ARGUMENT);
      } else {
        ASSERT_EQ(status[i], SURFER_OK);
        EXPECT_TRUE(has_vertex(results[i].get(), 1, 1, 1));
      }
    }
  }
}

class CApiFileTest : public ::testing::TestWithParam<std::string> {};

/** Compare against what the command line program computes and writes for the same input. */
TEST_P(CApiFileTest, MatchesCli) {
  std::cout << "Running C API " << GetParam() << std::endl;
  std::ifstream file(GetParam());
  BGLGraph graph = BGLGraph::create_from_graphml(file);

  /* Files have decimal numbers, while the C interface has doubles.  Use the latter for both. */
  Input in;
  for (auto vp = boost::vertices(graph); vp.first != vp.second; ++vp.first) {
    for (std::string* s : { &graph[*vp.first].x, &graph[*vp.first].y }) {
      in.vertices.push_back(std::strtod(s->c_str(), nullptr));
      *s = exact_decimal(in.vertices.back());
    }
  }
  for (auto ep = boost::edges(graph); ep.first != ep.second; ++ep.first) {
    in.edges.push_back(boost::source(*ep.first, graph));
    in.edges.push_back(boost::target(*ep.first, graph));
    std::string& w = graph[*ep.first].weight;
    in.weights.push_back(w.empty() ? 1. : std::strtod(w.c_str(), nullptr));
    w = exact_decimal(in.weights.back());
  }

  SkeletonStructure s{BasicInputFromBGL(graph)};
  s.initialize();
  s.wp.advance_to_end();
  std::stringstream obj;
  obj << std::setprecision(17);
  s.get_skeleton().write_obj(obj);

  std::vector<double> vertices;
  std::vector<Face> faces;
  double max_time = 0;
  for (std::string line; std::getline(obj, line); ) {
    std::istringstream items(line);
    std::string type;
    items >> type;
    if (type == "v") {
      for (double d; items >> d; ) vertices.push_back(d);
      max_time = (std::max)(max_time, vertices.back());
    } else if (type == "f") {
      faces.emplace_back();
      for (uint32_t i; items >> i; ) faces.back().push_back(i-1);
    }
  }

  /* If nothing ever collapses, then all nodes are at time 0. */
  const double distance = max_time > 0 ? max_time / 3 : 1;
  Result r;
  ASSERT_EQ(in.compute(r, -1, {distance}), SURFER_OK) << surfer_last_error();

  ASSERT_EQ(3 * surfer_result_num_vertices(r.get()), vertices.size());
  for (size_t i=0; i<vertices.size(); ++i) {
    ASSERT_NEAR(surfer_result_vertices(r.get())[i], vertices[i], 1e-9 * (std::max)(1., std::abs(vertices[i])));
  }

  ASSERT_EQ(surfer_result_num_faces(r.get()), faces.size());
  const uint32_t* offsets = surfer_result_face_offsets(r.get());
  const uint32_t* face_vertices = surfer_result_face_vertices(r.get());
  std::vector<int> faces_per_edge(in.edges.size() / 2);
  for (size_t f=0; f<faces.size(); ++f) {
    const Face face(face_vertices + offsets[f], face_vertices + offsets[f+1]);
    ASSERT_EQ(normalized(face), normalized(faces[f])) << "face " << f;

    const uint32_t e = surfer_result_face_edges(r.get())[f];
    if (e != SURFER_NO_EDGE) ++faces_per_edge.at(e);
  }
  EXPECT_EQ(faces_per_edge, std::vector<int>(faces_per_edge.size(), 2));

  const auto expected_offset = s.get_skeleton().make_offset(NT(distance));
  ASSERT_EQ(surfer_result_num_offset_segments(r.get(), 0), expected_offset.size());
  const double* segment = surfer_result_offset_segments(r.get(), 0);
  for (const Segment_2& e : expected_offset) {
    for (const Point_2& p : { e.source(), e.target() }) {
      for (const double d : { CGAL::to_double(p.x()), CGAL::to_double(p.y()) }) {
        ASSERT_NEAR(*segment++, d, 1e-9 * (std::max)(1., std::abs(d)));
      }
    }
  }
}

INSTANTIATE_TEST_SUITE_P(CApiFileTests, CApiFileTest, ::testing::ValuesIn(input_files));

int main(int argc, char **argv) {
  /* SURF_TEST_SKIP: comma-separated names (without extension) of input files to skip. */
  std::vector<std::string> skip;
  if (const char * const skip_env = std::getenv("SURF_TEST_SKIP")) {
    std::istringstream names(skip_env);
    for (std::string name; std::getline(names, name, ','); ) skip.push_back(name);
  }
  for (const auto& p : std::filesystem::recursive_directory_iterator(CMAKE_SOURCE_DIR "/test-data")) {
    if (p.path().extension() != ".graphml") continue;
    if (std::find(skip.begin(), skip.end(), p.path().stem().string()) != skip.end()) continue;
    input_files.push_back(p.path().string());
  }
  std::sort(input_files.begin(), input_files.end());

  /* For the reference computation; the library has its own logger. */
  el::Configurations conf;
  conf.setToDefault();
  conf.setGlobally(el::ConfigurationType::Enabled, "false");
  el::Loggers::setDefaultConfigurations(conf, true);

  testing::InitGoogleTest(&argc, argv);
  return RUN_ALL_TESTS();
}
