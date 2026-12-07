cmake_minimum_required(VERSION 3.22.1)
project(metro C)

# sched_setaffinity for system/UiCoreAffinity.kt; the SDK has no Java API for it.
add_library(metro SHARED affinity.c)
target_compile_options(metro PRIVATE -Os -fvisibility=hidden)
target_link_options(metro PRIVATE -s -Wl,--gc-sections)
