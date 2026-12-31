##
## OpenVPN 3 core for Android (NDK + CMake)
##
## The upstream OpenVPN 3 core is essentially header-only (550 .hpp vs. 4 .cpp
## in this revision), which is why upstream CMake never enumerates core
## sources: consumers compile the headers into their own translation units.
## This project therefore compiles the two translation units that actually
## carry core implementation - the ClientAPI (client/ovpncli.cpp) and
## openvpn/crypto/data_epoch.cpp - into a shared library that the JNI layer
## can link against.
##
## Dependencies (asio, lz4, fmt, jsoncpp, openssl, xxhash) are supplied as
## pre-built static libs for a single Android ABI via vcpkg. Upstream resolves
## these through pkg-config, which vcpkg does not satisfy for Android, so this
## project links the vcpkg CMake targets directly.
##

cmake_minimum_required(VERSION 3.22)

project(ovpn3_android CXX C)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_C_STANDARD 99)

if(NOT CMAKE_SYSTEM_NAME STREQUAL "Android")
    message(FATAL_ERROR
        "This project only configures for Android. Pass "
        "-DCMAKE_TOOLCHAIN_FILE=<vcpkg>/scripts/buildsystems/vcpkg.cmake "
        "-DVCPKG_CHAINLOAD_TOOLCHAIN_FILE=<ndk>/build/cmake/android.toolchain.cmake "
        "-DANDROID_ABI=arm64-v8a")
endif()

# Location of the OpenVPN 3 source tree (fetched by build-android.ps1).
set(OPENVPN3_DIR "${CMAKE_CURRENT_LIST_DIR}/../.native_build/openvpn3"
    CACHE PATH "OpenVPN 3 core source tree")

if(NOT EXISTS "${OPENVPN3_DIR}/client/ovpncli.cpp")
    message(FATAL_ERROR "OpenVPN 3 sources not found at ${OPENVPN3_DIR}. "
                        "Run native/build-android.ps1 first.")
endif()

set(OPENVPN3_CORE_SOURCES
    "${OPENVPN3_DIR}/client/ovpncli.cpp"
    "${OPENVPN3_DIR}/openvpn/crypto/data_epoch.cpp"
    # JNI bridge: instantiates OpenVPNClient and forwards core events/tun
    # properties to the Kotlin callback (com.freevpn.vpn.Ovpn3Callback).
    "${CMAKE_CURRENT_LIST_DIR}/jni/ovpn3_jni.cpp"
)

add_library(ovpn3core SHARED ${OPENVPN3_CORE_SOURCES})

target_include_directories(ovpn3core PRIVATE
    "${OPENVPN3_DIR}"
    "${OPENVPN3_DIR}/client"
)

# Mirror the defines upstream's add_corelibrary_dependencies() applies. The
# Android platform switch is NOT set here: openvpn/common/platform.hpp already
# defines OPENVPN_PLATFORM_ANDROID when CMAKE_SYSTEM_NAME is Android, so passing
# it on the command line only produces a macro-redefinition warning.
target_compile_definitions(ovpn3core PRIVATE
    ASIO_STANDALONE
    USE_ASIO
    HAVE_LZ4
    USE_OPENSSL
)

find_package(asio REQUIRED)
find_package(fmt REQUIRED)
find_package(lz4 REQUIRED)
find_package(OpenSSL REQUIRED)
find_package(xxHash REQUIRED)
find_package(jsoncpp REQUIRED)

target_link_libraries(ovpn3core PRIVATE
    asio::asio
    fmt::fmt
    LZ4::lz4
    OpenSSL::SSL
    OpenSSL::Crypto
    xxHash::xxhash
    JsonCpp::JsonCpp
)

# Android 15+ and the x86_64 emulator image enforce 16 KB ELF page alignment:
# the dynamic linker rejects any .so whose PT_LOAD segments are aligned to less
# than 16384 bytes ("has LOAD segments with invalid align"). NDK r26 still
# defaults to 4096, so the 16 KB alignment is requested explicitly at link time.
target_link_options(ovpn3core PRIVATE
    "-Wl,-z,common-page-size=16384"
    "-Wl,-z,max-page-size=16384"
)

target_compile_options(ovpn3core PRIVATE -Wall -Wno-unused-function)

set_target_properties(ovpn3core PROPERTIES
    OUTPUT_NAME "ovpn3core"
    PREFIX "lib"
)