cmake_minimum_required(VERSION 3.22.1)
project(blasterpdf CXX)

set(PDFIUM_DIR ${CMAKE_CURRENT_SOURCE_DIR}/pdfium/${ANDROID_ABI})

add_library(pdfium SHARED IMPORTED)
set_target_properties(pdfium PROPERTIES IMPORTED_LOCATION ${PDFIUM_DIR}/lib/libpdfium.so)

add_library(pdfjni SHARED pdfjni.cpp)
target_include_directories(pdfjni PRIVATE ${PDFIUM_DIR}/include)
target_compile_options(pdfjni PRIVATE -O2 -fvisibility=hidden)
target_link_libraries(pdfjni pdfium jnigraphics log)
