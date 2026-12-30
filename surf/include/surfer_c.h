/**  surfer2 -- a straight skeleton implementation
 *
 *  C interface, intended as the basis for bindings to other languages.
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
#ifndef SURFER_C_H
#define SURFER_C_H

#include <stddef.h>
#include <stdint.h>

#if defined(_WIN32)
  #if defined(SURFER_C_BUILD)
    #define SURFER_API __declspec(dllexport)
  #else
    #define SURFER_API __declspec(dllimport)
  #endif
#else
  #define SURFER_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

/* Threads: all functions may be called from any thread.  Computations are run
 * one at a time; concurrent calls to surfer_compute() wait for each other.
 * A result is immutable and holds no exact numbers, so it can be read from
 * several threads and freed from any thread. */

typedef enum surfer_status {
  SURFER_OK = 0,
  /** A parameter is unusable, e.g. a NULL pointer, a NaN, or an index out of range. */
  SURFER_ERROR_ARGUMENT = 1,
  /** The input is not a planar straight-line graph we can process, e.g. edges cross. */
  SURFER_ERROR_INPUT = 2,
  /** The input needs a feature that surfer2 does not implement. */
  SURFER_ERROR_NOT_IMPLEMENTED = 3,
  /** Something went wrong inside surfer2 or CGAL. */
  SURFER_ERROR_INTERNAL = 4,
  SURFER_ERROR_MEMORY = 5
} surfer_status;

/** The value used in surfer_result_face_edges() for faces without an input edge. */
#define SURFER_NO_EDGE UINT32_MAX

typedef struct surfer_result surfer_result;

/** The version of surfer2, as a static string. */
SURFER_API const char* surfer_version(void);

/** Describes the most recent failure of surfer_compute() on the calling thread.
 *
 * Empty if the last call succeeded.  Valid until this thread's next call to surfer_compute(). */
SURFER_API const char* surfer_last_error(void);

/** Compute the straight skeleton of a planar straight-line graph.
 *
 * vertices:     x and y for each vertex, so 2 * num_vertices values.  Every vertex
 *               must be distinct and used by at least one edge, and they cannot all be
 *               on one line.
 * edges:        two vertex indices for each edge, so 2 * num_edges values.
 * weights:      one positive speed for each edge, or NULL if all should be 1.
 * component:    -1 for the skeleton of the entire plane, or the index of the only
 *               component to compute.  As with the --component option of the command
 *               line program, 0 and 1 are the left and right side if the input is a
 *               simple polygon.
 * offsets:      positive distances at which to compute offset curves, or NULL if
 *               num_offsets is 0.
 * result:       set to the result, or to NULL on failure.  Free it with surfer_result_free().
 */
SURFER_API surfer_status surfer_compute(
  const double* vertices, size_t num_vertices,
  const uint32_t* edges, size_t num_edges,
  const double* weights,
  int32_t component,
  const double* offsets, size_t num_offsets,
  surfer_result** result);

/** Free a result and all arrays obtained from it.  NULL is ignored. */
SURFER_API void surfer_result_free(surfer_result* result);

/* The arrays returned below belong to the result and are valid until it is freed. */

/** Number of skeleton nodes, including the input vertices. */
SURFER_API size_t surfer_result_num_vertices(const surfer_result* result);
/** x, y, and time for each skeleton node. */
SURFER_API const double* surfer_result_vertices(const surfer_result* result);

/** Number of faces: one for each side of an input edge that was processed, plus those
 * that start at the end of an input edge (at vertices of degree one). */
SURFER_API size_t surfer_result_num_faces(const surfer_result* result);
/** Face i consists of the elements face_offsets[i] up to but excluding face_offsets[i+1]
 * of surfer_result_face_vertices().  Has num_faces + 1 elements. */
SURFER_API const uint32_t* surfer_result_face_offsets(const surfer_result* result);
/** The indices of the skeleton nodes around each face.
 *
 * An unbounded face extends to infinity between its last and its first node. */
SURFER_API const uint32_t* surfer_result_face_vertices(const surfer_result* result);
/** For each face, the index of the input edge it belongs to, or SURFER_NO_EDGE. */
SURFER_API const uint32_t* surfer_result_face_edges(const surfer_result* result);
/** For each face, 1 if it is unbounded and 0 otherwise. */
SURFER_API const uint8_t* surfer_result_face_unbounded(const surfer_result* result);

/** Number of requested offset distances. */
SURFER_API size_t surfer_result_num_offsets(const surfer_result* result);
/** Number of line segments of the offset curve at the given index into the requested
 * offsets, or 0 if there is no such index. */
SURFER_API size_t surfer_result_num_offset_segments(const surfer_result* result, size_t offset);
/** x0, y0, x1, y1 for each line segment, in no particular order.  NULL if there is no such index. */
SURFER_API const double* surfer_result_offset_segments(const surfer_result* result, size_t offset);

#ifdef __cplusplus
}
#endif

#endif
