cmake_minimum_required(VERSION 3.22.1)
project(elf_capstone)

add_library(elf_capstone SHARED elf_capstone.cpp)

target_include_directories(elf_capstone PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/capstone/include)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(CAPSTONE_STATIC ${CMAKE_CURRENT_SOURCE_DIR}/capstone/arm64-v8a/libcapstone.a)
elseif (ANDROID_ABI STREQUAL "armeabi-v7a")
    set(CAPSTONE_STATIC ${CMAKE_CURRENT_SOURCE_DIR}/capstone/armeabi-v7a/libcapstone.a)
else()
    message(FATAL_ERROR "No Capstone static library for ABI ${ANDROID_ABI}")
endif()

target_link_libraries(elf_capstone ${CAPSTONE_STATIC} log)
set_target_properties(elf_capstone PROPERTIES CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)
