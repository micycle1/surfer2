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

#include "SkeletonStructure.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <map>
#include <memory>
#include <mutex>
#include <new>
#include <set>
#include <string>
#include <utility>
#include <vector>

/* Only plain numbers in here.  CORE's exact numbers are allocated from thread local
 * pools, so they must not outlive the call, or thread, that made them. */
struct surfer_result {
  std::vector<double> vertices;
  std::vector<uint32_t> face_offsets;
  std::vector<uint32_t> face_vertices;
  std::vector<uint32_t> face_edges;
  std::vector<uint8_t> face_unbounded;
  std::vector<std::vector<double>> offsets;
};

namespace {

using IndexPair = std::pair<uint32_t, uint32_t>;

class ArgumentError : public std::runtime_error {
  using std::runtime_error::runtime_error;
};

struct Arguments {
  const double* vertices;
  size_t num_vertices;
  const uint32_t* edges;
  size_t num_edges;
  const double* weights;
  int32_t component;
  const double* offsets;
  size_t num_offsets;

  void validate() const {
    /* Leave room for indices of the vertices and faces that get added. */
    constexpr size_t max_count = std::numeric_limits<int32_t>::max() / 16;

    if (!vertices || num_vertices == 0) throw ArgumentError("There are no vertices.");
    if (!edges || num_edges == 0) throw ArgumentError("There are no edges.");
    if (!offsets && num_offsets > 0) throw ArgumentError("offsets is NULL but num_offsets is not 0.");
    if (num_vertices > max_count || num_edges > max_count) throw ArgumentError("The input is too large.");
    if (component < -1) throw ArgumentError("component must be -1 or the index of a component.");

    for (size_t i=0; i<num_vertices; ++i) {
      if (!std::isfinite(vertices[2*i]) || !std::isfinite(vertices[2*i+1])) {
        throw ArgumentError("Vertex " + std::to_string(i) + " has a coordinate that is not finite.");
      }
    }

    std::vector<bool> used(num_vertices, false);
    std::set<IndexPair> seen;
    for (size_t i=0; i<num_edges; ++i) {
      const std::string name = "Edge " + std::to_string(i);
      const uint32_t u = edges[2*i];
      const uint32_t v = edges[2*i+1];
      if (u >= num_vertices || v >= num_vertices) throw ArgumentError(name + " refers to a vertex that does not exist.");
      if (u == v) throw ArgumentError(name + " starts and ends at the same vertex.");
      if (!seen.insert(sorted_tuple(u, v)).second) throw ArgumentError(name + " is a duplicate of an earlier edge.");
      if (weights && !(std::isfinite(weights[i]) && weights[i] > 0)) {
        throw ArgumentError(name + " has a weight that is not a positive number.");
      }
      used[u] = used[v] = true;
    }
    const auto unused = std::find(used.begin(), used.end(), false);
    if (unused != used.end()) {
      throw ArgumentError("Vertex " + std::to_string(unused - used.begin()) + " is not used by any edge.");
    }

    for (size_t i=0; i<num_offsets; ++i) {
      if (!(std::isfinite(offsets[i]) && offsets[i] > 0)) {
        throw ArgumentError("Offset " + std::to_string(i) + " is not a positive number.");
      }
    }
  }
};

class BasicInputFromArrays : public BasicInput {
  public:
    explicit BasicInputFromArrays(const Arguments& args) {
      std::vector<unsigned> degree(args.num_vertices, 0);
      for (size_t i=0; i<2*args.num_edges; ++i) {
        ++degree[args.edges[i]];
      }
      for (size_t i=0; i<args.num_vertices; ++i) {
        add_vertex(Vertex(Point_2(NT(args.vertices[2*i]), NT(args.vertices[2*i+1])), degree[i], i));
      }
      for (size_t i=0; i<args.num_edges; ++i) {
        add_edge(args.edges[2*i], args.edges[2*i+1], args.weights ? NT(args.weights[i]) : CORE_ONE);
      }
      finalize();
    }
};

/** Finds the input edge at which a face starts, by the location of its end points.
 *
 * Input coordinates are doubles, so converting them back from exact numbers is lossless. */
class InputEdgeLookup {
  private:
    std::map<std::pair<double, double>, uint32_t> vertex_index;
    std::map<IndexPair, uint32_t> edge_index;

  public:
    explicit InputEdgeLookup(const Arguments& args) {
      for (size_t i=0; i<args.num_vertices; ++i) {
        vertex_index.emplace(std::make_pair(args.vertices[2*i], args.vertices[2*i+1]), i);
      }
      for (size_t i=0; i<args.num_edges; ++i) {
        edge_index.emplace(sorted_tuple(args.edges[2*i], args.edges[2*i+1]), i);
      }
    }

    uint32_t find(const SkeletonDCELHalfedge& he) const {
      if (!he.is_emanating_input()) return SURFER_NO_EDGE;
      const auto u = vertex_index.find(location(*he.vertex()));
      const auto v = vertex_index.find(location(*he.opposite()->vertex()));
      if (u != vertex_index.end() && v != vertex_index.end()) {
        const auto e = edge_index.find(sorted_tuple(u->second, v->second));
        if (e != edge_index.end()) return e->second;
      }
      SURF_FAIL(INTERNAL, EXIT_FAILURE, "Internal error: cannot find the input edge of a face.");
    }

  private:
    static std::pair<double, double> location(const SkeletonDCELVertex& v) {
      return std::make_pair(CGAL::to_double(v.point().x()), CGAL::to_double(v.point().y()));
    }
};

std::unique_ptr<surfer_result>
compute(const Arguments& args) {
  SkeletonStructure s{BasicInputFromArrays(args)};
  s.initialize(args.component);
  s.wp.advance_to_end();

  const SkeletonDCEL& skeleton = s.get_skeleton();
  const InputEdgeLookup input_edges(args);
  auto result = std::make_unique<surfer_result>();

  const auto& points = skeleton.get_points();
  result->vertices.reserve(3 * points.size());
  for (const Point_3& p : points) {
    result->vertices.push_back(CGAL::to_double(p.x()));
    result->vertices.push_back(CGAL::to_double(p.y()));
    result->vertices.push_back(CGAL::to_double(p.z()));
  }

  const Point_3* const first_point = &*points.begin();
  result->face_offsets.push_back(0);
  for (auto f = skeleton.faces_begin(); f != skeleton.faces_end(); ++f) {
    const SkeletonDCELHalfedge* const base = *f->outer_ccbs_begin();
    const SkeletonDCELHalfedge* start = base;
    const SkeletonDCELHalfedge* he = base;
    uint32_t edge = SURFER_NO_EDGE;
    bool unbounded = false;
    bool ignored = false;
    do {
      ignored |= he->is_input() && !he->is_emanating_input();
      if (he->vertex()->has_null_point()) {
        /* This one is at infinity; begin with the node after it. */
        unbounded = true;
        start = he->next();
      } else if (edge == SURFER_NO_EDGE) {
        edge = input_edges.find(*he);
      }
      he = he->next();
    } while (he != base);
    /* If we do only one component, a filler face covers the other side of its input edges. */
    if (ignored) continue;

    he = start;
    do {
      if (!he->vertex()->has_null_point()) {
        result->face_vertices.push_back(&he->vertex()->point() - first_point);
      }
      he = he->next();
    } while (he != start);

    result->face_offsets.push_back(result->face_vertices.size());
    result->face_edges.push_back(edge);
    result->face_unbounded.push_back(unbounded);
  }

  for (size_t i=0; i<args.num_offsets; ++i) {
    std::vector<double> segments;
    for (const Segment_2& segment : skeleton.make_offset(NT(args.offsets[i]))) {
      for (const Point_2& p : { segment.source(), segment.target() }) {
        segments.push_back(CGAL::to_double(p.x()));
        segments.push_back(CGAL::to_double(p.y()));
      }
    }
    result->offsets.push_back(std::move(segments));
  }
  return result;
}

/** We report errors to the caller, and a library should not write to its host's stderr. */
void
disable_logging() {
  el::Configurations conf;
  conf.setToDefault();
  conf.setGlobally(el::ConfigurationType::ToFile, "false");
  conf.setGlobally(el::ConfigurationType::ToStandardOutput, "false");
  conf.setGlobally(el::ConfigurationType::Enabled, "false");
  el::Loggers::setDefaultConfigurations(conf, true);
}

std::string&
last_error() {
  static thread_local std::string message;
  return message;
}

surfer_status
fail(surfer_status status, const char* message) noexcept {
  try {
    last_error() = message;
  } catch (...) {
    /* Not enough memory for the message; the status will have to do. */
  }
  return status;
}

} // namespace

const char*
surfer_version(void) {
  return VERSIONGIT;
}

const char*
surfer_last_error(void) {
  return last_error().c_str();
}

surfer_status
surfer_compute(
  const double* vertices, size_t num_vertices,
  const uint32_t* edges, size_t num_edges,
  const double* weights,
  int32_t component,
  const double* offsets, size_t num_offsets,
  surfer_result** result
) {
  /* Logging and some counters are global. */
  static std::mutex mutex;
  static std::once_flag logging_disabled;

  last_error().clear();
  if (!result) return fail(SURFER_ERROR_ARGUMENT, "result is NULL.");
  *result = nullptr;

  try {
    const Arguments args { vertices, num_vertices, edges, num_edges, weights, component, offsets, num_offsets };
    args.validate();

    const std::lock_guard<std::mutex> lock(mutex);
    std::call_once(logging_disabled, disable_logging);
    *result = compute(args).release();
    return SURFER_OK;
  } catch (const ArgumentError& e) {
    return fail(SURFER_ERROR_ARGUMENT, e.what());
  } catch (const SurfError& e) {
    switch (e.kind()) {
      case SurfError::Kind::INVALID_INPUT:   return fail(SURFER_ERROR_INPUT, e.what());
      case SurfError::Kind::NOT_IMPLEMENTED: return fail(SURFER_ERROR_NOT_IMPLEMENTED, e.what());
      case SurfError::Kind::INTERNAL:        break;
    }
    return fail(SURFER_ERROR_INTERNAL, e.what());
  } catch (const std::bad_alloc&) {
    return fail(SURFER_ERROR_MEMORY, "Out of memory.");
  } catch (const std::exception& e) {
    return fail(SURFER_ERROR_INTERNAL, e.what());
  } catch (...) {
    return fail(SURFER_ERROR_INTERNAL, "Unknown error.");
  }
}

void
surfer_result_free(surfer_result* result) {
  delete result;
}

size_t surfer_result_num_vertices(const surfer_result* result) { return result->vertices.size() / 3; }
const double* surfer_result_vertices(const surfer_result* result) { return result->vertices.data(); }

size_t surfer_result_num_faces(const surfer_result* result) { return result->face_edges.size(); }
const uint32_t* surfer_result_face_offsets(const surfer_result* result) { return result->face_offsets.data(); }
const uint32_t* surfer_result_face_vertices(const surfer_result* result) { return result->face_vertices.data(); }
const uint32_t* surfer_result_face_edges(const surfer_result* result) { return result->face_edges.data(); }
const uint8_t* surfer_result_face_unbounded(const surfer_result* result) { return result->face_unbounded.data(); }

size_t surfer_result_num_offsets(const surfer_result* result) { return result->offsets.size(); }

size_t
surfer_result_num_offset_segments(const surfer_result* result, size_t offset) {
  return offset < result->offsets.size() ? result->offsets[offset].size() / 4 : 0;
}

const double*
surfer_result_offset_segments(const surfer_result* result, size_t offset) {
  return offset < result->offsets.size() ? result->offsets[offset].data() : nullptr;
}
