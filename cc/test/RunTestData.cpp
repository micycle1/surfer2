/**  surfer2 -- a straight skeleton implementation
 *
 *  Copyright 2015 -- 2019 Peter Palfrader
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
#include "gtest/gtest.h"

#include <algorithm>
#include <cstdlib>
#include <filesystem>
#include <sstream>
#ifdef _WIN32
  #include <io.h>
#else
  #include <unistd.h>
#endif

/* defined in main.cpp when SURF_TEST_SUITE is defined */
int run_surfer(int argc, char *argv[]);

std::vector<std::string> input_files;

class SurferRunTest :
    public ::testing::TestWithParam<std::string> {};


static int
call_surfer(std::vector<std::string> args) {
  std::vector<const char*> cmdv;

  std::transform(args.begin(), args.end(), std::back_inserter(cmdv),
    [](std::string &s) { return s.c_str(); });
  char **cmd = const_cast<char**>(cmdv.data());

  std::cout << "Running ";
  for (auto a : cmdv) {
    std::cout << a << " ";
  };
  std::cout << std::endl;


  int ret = run_surfer(cmdv.size(), &cmd[0]);
  exit(ret);
}

TEST_P(SurferRunTest, Run) {
  std::vector<std::string> args;

  args.push_back( /* <dummy> */ "surfer");
  args.push_back(GetParam());
  #ifdef _WIN32
    args.push_back("NUL");
  #else
    args.push_back("/dev/null");
  #endif

  EXPECT_EXIT(call_surfer(args), ::testing::ExitedWithCode(0), "All done.");
}

INSTANTIATE_TEST_SUITE_P(SurferRunTests,
                        SurferRunTest,
                        ::testing::ValuesIn(input_files));

static bool
has_suffix(const std::string &path, const std::string &suffix) {
  if (suffix.size() > path.size()) return false;
  return path.compare(path.size() - suffix.size(), suffix.size(), suffix) == 0;
}

int main(int argc, char **argv) {
  /* SURF_TEST_SKIP: comma-separated names (without extension) of input files to skip. */
  std::vector<std::string> skip;
  if (const char * const skip_env = std::getenv("SURF_TEST_SKIP")) {
    std::istringstream names(skip_env);
    for (std::string name; std::getline(names, name, ','); ) skip.push_back(name);
  }

  for(auto& p : std::filesystem::recursive_directory_iterator(CMAKE_SOURCE_DIR "/test-data")) {
    if (has_suffix(p.path().string(), ".graphml")) {
      if (std::find(skip.begin(), skip.end(), p.path().stem().string()) != skip.end()) continue;
      input_files.push_back(p.path().string());
    }
  }
  testing::InitGoogleTest(&argc, argv);
  return RUN_ALL_TESTS();
}
