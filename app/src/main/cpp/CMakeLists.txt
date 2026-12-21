cmake_minimum_required(VERSION 3.22.1)
project("envsensorhook")

add_library(envsensorhook SHARED sensor_hook.cpp)

target_compile_options(envsensorhook PRIVATE
    -O2
    -Wall
    -fvisibility=hidden
    -mbranch-protection=standard
)

find_library(log-lib log)

target_link_libraries(envsensorhook ${log-lib})
