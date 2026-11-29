package com.cinemahub.app.data.model

import com.google.gson.annotations.SerializedName
import java.io.Serializable

data class SubtitleTrack(
    @SerializedName("id") val id: String = "",
    @SerializedName("language") val language: String = "id",
    @SerializedName("displayLanguage") val displayLanguage: String = "Bahasa Indonesia",
    @SerializedName("url") val url: String = "",
    @SerializedName("format") val format: String = "srt",
    @SerializedName("fileName") val fileName: String? = null
) : Serializable

data class SubtitleResponse(
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("subtitles") val subtitles: List<SubtitleTrack> = emptyList(),
    @SerializedName("message") val message: String? = null
) : Serializable
