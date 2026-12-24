package com.notificationreader.app.notification

data class ParsedMessage(
    val packageName: String,
    val notificationKey: String,
    val sender: String,
    val text: String,
    val messageTimestamp: Long?
)
