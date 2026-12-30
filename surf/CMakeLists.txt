project (surf VERSION "${SURFVERSION}" DESCRIPTION "surflib")

INCLUDE (CheckTypeSize)


if ( NOT MSVC )
  set_source_files_properties(easyloggingpp/src/easylogging++.cc PROPERTIES COMPILE_FLAGS "-Wno-float-equal -Wno-missing-noreturn")
endif()

find_package( CGAL COMPONENTS Core )
if ( NOT CGAL_FOUND )
  message(STATUS "CGAL not found.")
  return()
endif()
message("CMAKE_BUILD_TYPE is ${CMAKE_BUILD_TYPE}. CGAL_USE_FILE is ${CGAL_USE_FILE}" )
message("CMAKE_BUILD_TYPE is ${CMAKE_BUILD_TYPE}." )
set ( CGAL_BUILD_TYPE_INIT ${CMAKE_BUILD_TYPE} )
# CGAL 6 removed the use-file; linking against ${CGAL_LIBRARIES} is sufficient there.
if ( CGAL_USE_FILE )
  include( ${CGAL_USE_FILE} )
endif()

find_package( Boost REQUIRED graph iostreams)
if ( NOT Boost_FOUND )
  message(STATUS "Boost not found.")
  return()
endif()

#find_package(MPFI)
#if ( NOT MPFR_FOUND )
#  message(STATUS "MPFI not found.")
#  return()
#endif()
#include(${MPFI_USE_FILE})

#include( CGAL_CreateSingleSourceCGALProgram )

include_directories(${Boost_INCLUDE_DIRS})

# COMPILER SETTINGS

if ( NOT MSVC )
  # set( CMAKE_CXX_FLAGS_DEBUG  "${CMAKE_CXX_FLAGS_DEBUG} -Werror" )
endif()

# BINARIES AND SOURCES

# cause easylogging to pretty please don't print to stdout.

add_library(surflib
  src/cgaltools.cpp
  src/BGLGraph.cpp
  src/SkeletonDCEL.cpp
  src/SkeletonStructure.cpp
  src/BasicInput.cpp
  src/BasicTriangulation.cpp
  src/EventQueue.cpp
  src/KineticTriangulation.cpp
  src/KineticTriangle.cpp
  src/WavefrontEdge.cpp
  src/WavefrontVertex.cpp
  src/CollapseSpec.cpp
  src/tools.cpp
  src/surf.cpp
  easyloggingpp/src/easylogging++.cc
  )
set_target_properties(surflib PROPERTIES VERSION ${PROJECT_VERSION} POSITION_INDEPENDENT_CODE ON)

target_link_libraries(surflib ${Boost_LIBRARIES})
target_link_libraries(surflib ${CGAL_LIBRARIES} ${CGAL_3RD_PARTY_LIBRARIES})

set_target_properties(surflib PROPERTIES PUBLIC_HEADER include/tools.h)

target_compile_definitions(surflib PRIVATE ELPP_CUSTOM_COUT=std::cerr)

target_include_directories(surflib PRIVATE include)
target_include_directories(surflib PRIVATE src)

# Only compile the checks below, and make sure they find the same CGAL as we do.
# CGAL's own headers do not build with our -Werror=switch-enum, so drop it for the checks.
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
set(SURF_SAVED_CXX_FLAGS "${CMAKE_CXX_FLAGS}")
string(REPLACE "-Werror=switch-enum" "" CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS}")
try_compile(HAVE_INTERSECTION_OF_CONSTRAINTS_EXCEPTION
  "${CMAKE_BINARY_DIR}/temp"
  SOURCES "${PROJECT_SOURCE_DIR}/../cmake/tests/test_CGAL__Intersection_of_constraints_exception.cpp"
  CMAKE_FLAGS "-DINCLUDE_DIRECTORIES=${CGAL_INCLUDE_DIRS};${Boost_INCLUDE_DIRS}" )

# also checks for existance and puts it into HAVE_...
set(CMAKE_EXTRA_INCLUDE_FILES "CGAL/Constrained_triangulation_2.h")
set(CMAKE_REQUIRED_INCLUDES ${CGAL_INCLUDE_DIRS} ${Boost_INCLUDE_DIRS})
check_type_size("CGAL::No_constraint_intersection_tag" CGAL_NO_CONSTRAINT_INTERSECTION_TAG
                 LANGUAGE CXX)
set(CMAKE_EXTRA_INCLUDE_FILES)
set(CMAKE_REQUIRED_INCLUDES)
unset(CMAKE_TRY_COMPILE_TARGET_TYPE)
set(CMAKE_CXX_FLAGS "${SURF_SAVED_CXX_FLAGS}")


configure_file (
  "${PROJECT_SOURCE_DIR}/surfconfig.h.in"
  "${PROJECT_BINARY_DIR}/surfconfig.h"
  @ONLY
)

include(GNUInstallDirs)

# C INTERFACE

# Results have to be reliable, so this is only available with exact arithmetic.
if(NOT NT_USE_DOUBLE)
  add_library(surfer_c SHARED src/surfer_c.cpp)
  target_compile_definitions(surfer_c PRIVATE SURFER_C_BUILD)
  target_include_directories(surfer_c PUBLIC include)
  target_include_directories(surfer_c PRIVATE src)
  target_link_libraries(surfer_c PRIVATE surflib)
  set_target_properties(surfer_c PROPERTIES
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
    PUBLIC_HEADER include/surfer_c.h )
  if(UNIX AND NOT APPLE)
    # Export only our own functions, not those of the libraries we contain.
    set(SURFER_C_EXPORTS "${CMAKE_CURRENT_SOURCE_DIR}/src/surfer_c.map")
    target_link_options(surfer_c PRIVATE "-Wl,--version-script=${SURFER_C_EXPORTS}")
    set_target_properties(surfer_c PROPERTIES LINK_DEPENDS "${SURFER_C_EXPORTS}")
  endif()
  if(SURFER_C_STANDALONE)
    if(WIN32)
      target_link_options(surfer_c PRIVATE -static -s)
    else()
      target_link_options(surfer_c PRIVATE -static-libgcc -static-libstdc++ -s)
    endif()
  endif()
endif()

#### TESTING ##
if(TEST_SUITE)
  set( TEST_BINARY_NAME runtests )
  include(GoogleTest)
  add_executable( ${TEST_BINARY_NAME}
    test/TestBGLGraph.cpp
    test/TestHeap.cpp
    src/BGLGraph.cpp
    src/surf.cpp
    easyloggingpp/src/easylogging++.cc
    )
  gtest_add_tests(TARGET ${TEST_BINARY_NAME})

  if ( NOT MSVC )
    set_target_properties(${TEST_BINARY_NAME} PROPERTIES PRIVATE "-Wnofloat-equal")
  endif()
  target_include_directories(${TEST_BINARY_NAME} PRIVATE include)
  target_include_directories(${TEST_BINARY_NAME} PRIVATE src)
  target_include_directories(${TEST_BINARY_NAME} PRIVATE test)
  target_link_libraries(${TEST_BINARY_NAME} gtest gtest_main pthread )
  target_link_libraries(${TEST_BINARY_NAME} ${Boost_LIBRARIES} )
  target_link_libraries(${TEST_BINARY_NAME} ${CGAL_LIBRARIES} ${CGAL_3RD_PARTY_LIBRARIES})

  if ( NOT MSVC )
    target_compile_options(${TEST_BINARY_NAME} PRIVATE "-Wno-unused-function")
  endif()

  if(TARGET surfer_c)
    add_executable(runtests_c_api test/TestCApi.cpp test/c_api_from_c.c)
    gtest_add_tests(TARGET runtests_c_api SOURCES test/TestCApi.cpp)
    target_compile_definitions(runtests_c_api PRIVATE -DCMAKE_SOURCE_DIR="${CMAKE_SOURCE_DIR}")
    target_include_directories(runtests_c_api PRIVATE include src)
    target_link_libraries(runtests_c_api surfer_c surflib gtest pthread)
  endif()
ENDIF()
