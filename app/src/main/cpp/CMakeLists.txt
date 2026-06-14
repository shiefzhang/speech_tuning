cmake_minimum_required(VERSION 3.22.1)
project(speech_tuning_whisper)

set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(CMAKE_MODULE_LINKER_FLAGS "${CMAKE_MODULE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

if(NOT DEFINED WHISPER_CPP_DIR)
    message(FATAL_ERROR "WHISPER_CPP_DIR is required")
endif()

add_subdirectory(${WHISPER_CPP_DIR} whisper_cpp_build)

add_library(speech_tuning_whisper SHARED
        speech_tuning_whisper.cpp)

target_include_directories(speech_tuning_whisper PRIVATE
        ${WHISPER_CPP_DIR}/include
        ${WHISPER_CPP_DIR}/src)

find_library(log-lib log)

target_link_libraries(speech_tuning_whisper
        whisper
        android
        ${log-lib})

target_link_options(speech_tuning_whisper PRIVATE "-Wl,-z,max-page-size=16384")
