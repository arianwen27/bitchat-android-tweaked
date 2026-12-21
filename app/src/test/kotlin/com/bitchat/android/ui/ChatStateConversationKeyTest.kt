package com.bitchat.android.ui

import com.bitchat.android.geohash.ChannelID
import com.bitchat.android.geohash.GeohashChannel
import com.bitchat.android.geohash.GeohashChannelLevel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The conversation key identifies the timeline on screen. Every surface that stores
 * per-conversation settings (translation target and source) must derive it the same way,
 * or a setting picked in one place applies to a different conversation than the one shown.
 */
class ChatStateConversationKeyTest {

    @Test
    fun `a classic channel wins over any location selection`() {
        val key = ChatState.conversationKeyFor(
            currentChannel = "#synthetic",
            locationChannel = ChannelID.Location(
                GeohashChannel(GeohashChannelLevel.PROVINCE, "s000")
            )
        )
        assertEquals("channel:#synthetic", key)
    }

    @Test
    fun `a selected location channel maps to its geohash key`() {
        val key = ChatState.conversationKeyFor(
            currentChannel = null,
            locationChannel = ChannelID.Location(
                GeohashChannel(GeohashChannelLevel.CITY, "9z4x00")
            )
        )
        assertEquals("geo:9z4x00", key)
    }

    @Test
    fun `the mesh timeline and an absent selection share the mesh key`() {
        assertEquals("mesh", ChatState.conversationKeyFor(null, ChannelID.Mesh))
        assertEquals("mesh", ChatState.conversationKeyFor(null, null))
    }
}