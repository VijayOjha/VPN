package com.freevpn.ui

/**
 * Progress of the published server list.
 *
 * [EMPTY] means the source responded but published no usable server;
 * [ERROR] means the request itself failed. The two are never conflated.
 */
enum class ServerListStatus {
    IDLE,
    LOADING,
    LOADED,
    EMPTY,
    ERROR,
}