package com.example.data.entity

enum class TransferState {
    NONE,
    CONNECTING_P2P,
    TRANSFERRING,
    COMPLETED,
    CANCELLED,
    FAILED
}
