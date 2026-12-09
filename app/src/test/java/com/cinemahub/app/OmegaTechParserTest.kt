package com.cinemahub.app

import com.cinemahub.app.data.api.OmegaTechConfig
import com.cinemahub.app.data.dto.OmegaDownloadResponseDto
import com.cinemahub.app.data.dto.OmegaQualityDto
import com.cinemahub.app.data.repository.StreamRepository
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmegaTechParserTest {

    @Test
    fun formatByteSize_formatsMbAndGbCleanly() {
        assertEquals("944.8 MB", OmegaTechConfig.formatByteSize("990699827"))
        assertEquals("2.83 GB", OmegaTechConfig.formatByteSize("3035652676"))
        assertEquals("309.4 MB", OmegaTechConfig.formatByteSize("324412330"))
        assertEquals("", OmegaTechConfig.formatByteSize(null))
        assertEquals("", OmegaTechConfig.formatByteSize("invalid"))
    }

    @Test
    fun parseDownloadResponse_parsesQualitiesAndHandlesNullDirectUrlAndEmptyArrays() {
        val dto = OmegaDownloadResponseDto(
            statusCode = 200,
            success = true,
            source = "proxy.omegatech.app",
            subjectId = "123456",
            detailPath = "sample-movie-abc",
            season = 0,
            episode = 0,
            isMovie = true,
            qualities = listOf(
                OmegaQualityDto(
                    quality = "1080p",
                    resolution = "1080p",
                    format = "mp4",
                    size = "990699827",
                    streamUrl = "https://proxy.omegatech.app/stream?subjectId=123456&detailPath=sample-movie-abc&se=0&ep=0&quality=1080p",
                    downloadUrl = "https://proxy.omegatech.app/download?subjectId=123456&detailPath=sample-movie-abc&se=0&ep=0&quality=1080p",
                    directUrl = null,
                    url = "https://proxy.omegatech.app/stream?subjectId=123456&detailPath=sample-movie-abc&se=0&ep=0&quality=1080p"
                ),
                OmegaQualityDto(
                    quality = "720p",
                    resolution = "720",
                    format = "mp4",
                    size = "630445344",
                    streamUrl = "https://proxy.omegatech.app/stream?subjectId=123456&detailPath=sample-movie-abc&se=0&ep=0&quality=720p",
                    downloadUrl = "https://proxy.omegatech.app/download?subjectId=123456&detailPath=sample-movie-abc&se=0&ep=0&quality=720p",
                    directUrl = null,
                    url = "https://proxy.omegatech.app/stream?subjectId=123456&detailPath=sample-movie-abc&se=0&ep=0&quality=720p"
                )
            ),
            subtitles = emptyList(),
            audioTracks = emptyList()
        )

        val parsed = StreamRepository.parseDownloadResponse(dto, "Sample Movie")
        assertTrue(parsed.success)
        assertTrue(parsed.hasPlayableStream())
        assertEquals(200, parsed.statusCode)
        assertEquals(2, parsed.qualities.size)
        assertTrue(parsed.subtitles.isEmpty())

        // Free tier cap at 720p picks 720p
        val freePick = parsed.pickPreferredQuality(maxAllowedResolution = 720)
        assertNotNull(freePick)
        assertEquals(720, freePick!!.resolution)
        assertEquals("601.2 MB", freePick.readableSize)

        // VIP tier picks 1080p
        val vipPick = parsed.pickPreferredQuality(maxAllowedResolution = Int.MAX_VALUE)
        assertNotNull(vipPick)
        assertEquals(1080, vipPick!!.resolution)
        assertEquals("944.8 MB", vipPick.readableSize)
    }

    @Test
    fun parseDownloadResponse_fallsBackToBestQualityUrlWhenQualitiesEmpty() {
        val dto = OmegaDownloadResponseDto(
            statusCode = 200,
            success = true,
            source = "proxy.omegatech.app",
            qualities = emptyList(),
            availableStreams = emptyList(),
            bestQualityUrl = "https://proxy.omegatech.app/stream?subjectId=99&detailPath=x&se=0&ep=0&quality=720p"
        )

        val parsed = StreamRepository.parseDownloadResponse(dto, "Fallback Movie")
        assertTrue(parsed.hasPlayableStream())
        assertEquals(
            "https://proxy.omegatech.app/stream?subjectId=99&detailPath=x&se=0&ep=0&quality=720p",
            parsed.pickPreferredQuality()?.streamUrl
        )
    }

    @Test
    fun parseDownloadResponse_handlesErrorStatusSafelyWithoutCrashing() {
        val dto = OmegaDownloadResponseDto(
            statusCode = 500,
            success = false,
            error = "Upstream timeout"
        )

        val parsed = StreamRepository.parseDownloadResponse(dto, "Broken Movie")
        assertFalse(parsed.success)
        assertFalse(parsed.hasPlayableStream())
        assertEquals("Upstream timeout", parsed.message)
    }

    @Test
    fun gsonDeserialization_handlesStringAndNumericResolutionAndPrioritizesDirectUrl() {
        val rawJson = """
            {
              "statusCode": 200,
              "success": true,
              "source": "mbx-core-gateway-v2",
              "subjectId": "999111",
              "detailPath": "demo-title-xyz",
              "season": 0,
              "episode": 0,
              "isMovie": true,
              "qualities": [
                {
                  "quality": "2160p",
                  "resolution": "2160p",
                  "format": "mp4",
                  "size": "1900000000",
                  "streamUrl": "https://proxy.omegatech.app/stream?q=2160p",
                  "downloadUrl": "https://proxy.omegatech.app/download?q=2160p",
                  "directUrl": "https://bcdnxw.hakunaymatata.com/resource/demo_2160.mp4?sign=abc"
                },
                {
                  "quality": "720p",
                  "resolution": 720,
                  "format": "mp4",
                  "size": "630445344",
                  "streamUrl": "https://proxy.omegatech.app/stream?q=720p",
                  "downloadUrl": "https://proxy.omegatech.app/download?q=720p",
                  "directUrl": "https://bcdnxw.hakunaymatata.com/resource/demo_720.mp4?sign=def"
                }
              ],
              "subtitles": [],
              "audioTracks": []
            }
        """.trimIndent()

        val dto = Gson().fromJson(rawJson, OmegaDownloadResponseDto::class.java)
        val parsed = StreamRepository.parseDownloadResponse(dto, "Demo Title")

        assertTrue(parsed.success)
        assertTrue(parsed.hasPlayableStream())
        assertEquals(2, parsed.qualities.size)
        assertEquals(2160, parsed.qualities[0].resolution)
        assertEquals(720, parsed.qualities[1].resolution)

        val candidates = parsed.qualities[1].playbackCandidates()
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].startsWith("https://bcdnxw.hakunaymatata.com/"))
        assertTrue(candidates[1].startsWith("https://proxy.omegatech.app/stream"))
        assertEquals(candidates[0], parsed.qualities[1].preferredDownloadUrl())
    }
}
