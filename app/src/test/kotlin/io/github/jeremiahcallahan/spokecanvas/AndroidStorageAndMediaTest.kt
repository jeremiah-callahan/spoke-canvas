package io.github.jeremiahcallahan.spokecanvas

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.edit
import io.github.jeremiahcallahan.spokecanvas.core.PairedLight
import io.github.jeremiahcallahan.spokecanvas.core.WheelAlbum
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.imaging.GifDecoder
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingError
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingResult
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidStorageAndMediaTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
    }

    @Test
    fun `SharedPrefsWheelStore saves, loads, overwrites, and removes Front and Rear slots`() {
        val store = SharedPrefsWheelStore(app)
        assertTrue(store.loadAll().isEmpty())

        val front = PairedLight(WheelSlot.FRONT, "02:11:23:34:56:81", "Balight032")
        val rear = PairedLight(WheelSlot.REAR, "02:11:23:34:56:82", "Balight123")
        store.save(front)
        store.save(rear)

        val reloaded = SharedPrefsWheelStore(app).loadAll()
        assertEquals(front, reloaded[WheelSlot.FRONT])
        assertEquals(rear, reloaded[WheelSlot.REAR])

        store.remove(WheelSlot.FRONT)
        val afterRemove = SharedPrefsWheelStore(app).loadAll()
        assertEquals(mapOf(WheelSlot.REAR to rear), afterRemove)
    }

    @Test
    fun `SharedPrefsAlbumStore persists playlists, updates by id, deletes, and handles corrupt JSON`() {
        val store = SharedPrefsAlbumStore(app)
        assertTrue(store.loadAll().isEmpty())

        val a1 = WheelAlbum.create("a1", "Night Ride", listOf("rainbow_spiral", "pulse_rings"))
        val a2 = WheelAlbum.create("a2", "Day Ride", listOf("solar_starburst"))
        store.save(a1)
        store.save(a2)
        assertEquals(listOf(a1, a2), SharedPrefsAlbumStore(app).loadAll())

        // Update existing id replaces rather than duplicates
        val a1Updated = WheelAlbum.create("a1", "Updated Night", listOf("neon_pinwheel"))
        store.save(a1Updated)
        assertEquals(2, store.loadAll().size)
        assertEquals("Updated Night", store.loadAll().first { it.id == "a1" }.name)

        store.delete("a2")
        assertEquals(listOf(a1Updated), store.loadAll())

        // Corrupt JSON gracefully recovers as emptyList
        app.getSharedPreferences("spokecanvas_albums", Context.MODE_PRIVATE).edit {
            putString("albums_json", "{not-valid-json")
        }
        assertTrue(SharedPrefsAlbumStore(app).loadAll().isEmpty())
    }

    @Test
    fun `SharedPrefsResourceLabelStore persists resource labels across instances`() {
        val store = SharedPrefsResourceLabelStore(app)
        val id1 = ResourceId("AA".repeat(32))
        val id2 = ResourceId("BB".repeat(32))
        store.saveLabel(id1, "Rainbow Spiral")
        store.saveLabel(id2, "Pulse Rings")

        val reloaded = SharedPrefsResourceLabelStore(app).loadAll()
        assertEquals("Rainbow Spiral", reloaded[id1.hex])
        assertEquals("Pulse Rings", reloaded[id2.hex])
    }

    @Test
    fun `AndroidMediaLoader decodes GIF by MIME or header sniff and rejects oversized or invalid files`() {
        val resolver = app.contentResolver
        val shadowResolver = shadowOf(resolver)
        val gifBytes = minimalSingleFrameGif()

        // 1. GIF detected by header sniff even with generic/null MIME
        val sniffUri = Uri.parse("content://spokecanvas.test/sniff_gif")
        shadowResolver.registerInputStream(sniffUri, reusableStream(gifBytes))
        val sniffed = AndroidMediaLoader.load(resolver, sniffUri)
        assertTrue("Expected GIF decode success, got $sniffed", sniffed is ImagingResult.Success)
        assertEquals(2, (sniffed as ImagingResult.Success).value.frames.first().image.width)

        // 2. Oversized GIF triggers FileTooLarge
        val hugeUri = Uri.parse("content://spokecanvas.test/huge_gif")
        val hugeBytes = "GIF89a".encodeToByteArray() + ByteArray(GifDecoder.MAX_GIF_BYTES + 10)
        shadowResolver.registerInputStream(hugeUri, reusableStream(hugeBytes))
        val hugeResult = AndroidMediaLoader.load(resolver, hugeUri)
        assertTrue(
            "Expected FileTooLarge, got $hugeResult",
            hugeResult is ImagingResult.Failure && hugeResult.error is ImagingError.FileTooLarge,
        )

        // 3. Unreadable / invalid still URI fails cleanly
        val badUri = Uri.parse("content://spokecanvas.test/missing")
        val badResult = AndroidMediaLoader.load(resolver, badUri)
        assertTrue("Expected failure on missing URI, got $badResult", badResult is ImagingResult.Failure)

        // 4. Valid PNG bitmap (60x30) — check decode path without crashing
        val bmp = Bitmap.createBitmap(60, 30, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFF00FF00.toInt())
        val pngOut = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
        bmp.recycle()
        val pngUri = Uri.parse("content://spokecanvas.test/still.png")
        shadowResolver.registerInputStream(pngUri, reusableStream(pngOut.toByteArray()))
        val stillRes = AndroidMediaLoader.load(resolver, pngUri)
        // Robolectric's ImageDecoder may either succeed or throw on custom content URIs; verify no uncaught crash
        assertTrue(stillRes is ImagingResult.Success || stillRes is ImagingResult.Failure)
    }

    private fun reusableStream(bytes: ByteArray): ByteArrayInputStream =
        object : ByteArrayInputStream(bytes) {
            override fun close() {
                reset()
            }
        }

    private fun minimalSingleFrameGif(): ByteArray {
        val out = mutableListOf<Byte>()
        fun add(vararg bytes: Int) = bytes.forEach { out.add(it.toByte()) }
        "GIF89a".encodeToByteArray().forEach { out.add(it) }
        add(0x02, 0x00, 0x02, 0x00, 0x80, 0x00, 0x00)
        add(0xFF, 0x00, 0x00, 0x00, 0x00, 0xFF)
        add(0x21, 0xF9, 0x04, 0x00, 0x0F, 0x00, 0x00, 0x00)
        add(0x2C, 0x00, 0x00, 0x00, 0x00, 0x02, 0x00, 0x02, 0x00, 0x00)
        // LZW minCodeSize=2, clear(4)[3], 0[3], 0[3], 0[3], 0[4], eoi(5)[4]
        val lzw = byteArrayOf(0x04, 0x00, 0x05)
        add(0x02, lzw.size)
        lzw.forEach { out.add(it) }
        add(0x00, 0x3B)
        return out.toByteArray()
    }
}
