/* Compiled as C, to make sure that surfer_c.h can be used from C. */
#include "surfer_c.h"

int c_api_from_c(void);

int c_api_from_c(void) {
  const double vertices[] = { 0,0, 4,0, 0,3 };
  const uint32_t edges[] = { 0,1, 1,2, 2,0 };
  surfer_result* result = NULL;
  size_t i;
  int found = 0;

  if (surfer_compute(vertices, 3, edges, 3, NULL, -1, NULL, 0, &result) != SURFER_OK) return 1;

  /* The skeleton of a triangle meets in the centre of its incircle, which has radius 1 here. */
  for (i = 0; i < surfer_result_num_vertices(result); ++i) {
    const double* v = surfer_result_vertices(result) + 3*i;
    if (v[0] > 0.999 && v[0] < 1.001 && v[1] > 0.999 && v[1] < 1.001 && v[2] > 0.999 && v[2] < 1.001) found = 1;
  }
  surfer_result_free(result);
  return found ? 0 : 2;
}
