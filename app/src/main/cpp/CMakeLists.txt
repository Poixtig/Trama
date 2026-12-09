cmake_minimum_required(VERSION 3.22.1)
project(trama_jni C)

add_library(trama_jni SHARED trama_jni.c)

target_link_libraries(
    trama_jni
    dl
    log
)
