package com.mahaesuvidha.upitracker

data class Transaction(
    val id: Long = 0,
    val person: String,
    val amountPaise: Long,
    val type: String,
    val app: String,
    val date: String,
    val note: String = "",
    val phoneNumber: String = ""
)
