package com.cinemahub.app.data.model

import java.io.Serializable

data class CastMember(
    val name: String,
    val role: String,
    val avatarUrl: String = ""
) : Serializable
