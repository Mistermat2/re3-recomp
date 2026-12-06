/* Force-included when building pcrecomp's native32 runtime with llvm-mingw clang instead of
 * MSVC. native32 needs MSVC-style inline asm (clang: -fms-extensions -fasm-blocks) and checks
 * _MSC_VER; defining it before the MinGW headers load breaks them, so load them first. */
#ifndef RE3_CLANG_MSVC_SHIM_H
#define RE3_CLANG_MSVC_SHIM_H
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
/* MinGW makes these macros; clang's MSVC-mode intrin.h declares them as functions. */
#undef _ReadWriteBarrier
#undef _ReadBarrier
#undef _WriteBarrier
#ifndef _MSC_VER
#define _MSC_VER 1929
#endif
#ifndef _M_IX86
#define _M_IX86 600
#endif
#endif
