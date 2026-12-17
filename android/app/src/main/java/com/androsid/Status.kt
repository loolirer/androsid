package com.androsid

sealed interface Status {
    data class Setup(val steps: List<String>) : Status
    data class Running(val fields: Map<String, String>) : Status
    data class Failed(val reason: String) : Status
}
