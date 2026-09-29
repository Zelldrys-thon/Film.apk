package com.cinemahub.app.data.model

import com.google.gson.annotations.SerializedName
import java.io.Serializable

data class StreamResponse(
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("source") val source: String? = null,
    @SerializedName("title") val title: String? = null,
    @SerializedName("year") val year: String? = null,
    @SerializedName("primaryStreamUrl") val primaryStreamUrl: String? = null,
    @SerializedName("primaryStreamType") val primaryStreamType: String? = null,
    @SerializedName("servers") val servers: List<StreamServer> = emptyList(),
    @SerializedName("message") val message: String? = null
) : Serializable

data class StreamServer(
    @SerializedName("name") val name: String = "",
    @SerializedName("url") val url: String = "",
    @SerializedName("type") val type: String = "embed"
) : Serializable
