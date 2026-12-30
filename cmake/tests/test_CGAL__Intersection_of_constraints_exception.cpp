#include <stdlib.h>

#include <CGAL/Constrained_Delaunay_triangulation_2.h>

// The exception does not depend on the kernel, so use one that needs no CORE/GMP setup.
#include <CGAL/Simple_cartesian.h>
using Kernel  = CGAL::Simple_cartesian<double>;
using T = CGAL::Constrained_Delaunay_triangulation_2<Kernel>;

int main(int, char**) {
  try {
  } catch (T::Intersection_of_constraints_exception &err) {
  }
  exit(0);
}
