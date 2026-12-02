cmake_minimum_required(VERSION 3.22.1)
project("checkers_jni")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(
    checkers_jni
    SHARED
    checkers_engine.cpp
    checkers_jni.cpp
)

find_library(log-lib log)

target_link_libraries(
    checkers_jni
    ${log-lib}
)

target_link_options(
    checkers_jni
    PRIVATE
    "-Wl,-z,max-page-size=16384"
)
