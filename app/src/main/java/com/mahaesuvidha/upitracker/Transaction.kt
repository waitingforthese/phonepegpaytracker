package com.mahaesuvidha.upitracker

data class Transaction(
    val rowId: Long,
    val mobileNumber: String,
    val name: String,
    val amountPaise: Long
)
