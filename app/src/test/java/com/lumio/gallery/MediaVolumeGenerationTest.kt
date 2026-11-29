package com.lumio.gallery

import android.provider.MediaStore
import com.lumio.gallery.data.readVolumeGenerations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertSame
import org.junit.Test

class MediaVolumeGenerationTest {
    private val primary = MediaStore.VOLUME_EXTERNAL_PRIMARY
    private val usb = "1234-abcd"

    @Test fun startupKeepsPrimaryMediaWhenRemovableVolumeIsNotAttached() {
        val result = readVolumeGenerations(linkedSetOf(usb, primary)) { volume ->
            if (volume == usb) throw IllegalArgumentException("Volume $usb not found")
            "primary" to 7L
        }
        assertEquals(mapOf(primary to ("primary" to 7L)), result)
    }

    @Test fun refreshTracksMountAndDisconnectWithoutDiscardingPrimaryGeneration() {
        val primaryOnly = mapOf(primary to ("primary" to 7L))
        fun read(mounted: Set<String>, available: Boolean) = readVolumeGenerations(mounted) { volume ->
            if (volume == primary) "primary" to 7L else {
                if (!available) throw IllegalArgumentException("Volume $usb not found")
                "removable" to 2L
            }
        }
        assertEquals(primaryOnly, read(setOf(primary), false))
        assertEquals(primaryOnly + (usb to ("removable" to 2L)), read(setOf(primary, usb), true))
        assertEquals(primaryOnly, read(setOf(primary, usb), false))
        assertEquals(primaryOnly, read(setOf(primary), false))
    }

    @Test fun unrelatedArgumentErrorsAndPrimaryVolumeErrorsStillPropagate() {
        val badRequest = IllegalArgumentException("Invalid generation request")
        val missingPrimary = IllegalArgumentException("Volume $primary not found")
        assertSame(badRequest, assertThrows(IllegalArgumentException::class.java) {
            readVolumeGenerations(setOf(usb)) { throw badRequest }
        })
        assertSame(missingPrimary, assertThrows(IllegalArgumentException::class.java) {
            readVolumeGenerations(setOf(primary)) { throw missingPrimary }
        })
    }
}
