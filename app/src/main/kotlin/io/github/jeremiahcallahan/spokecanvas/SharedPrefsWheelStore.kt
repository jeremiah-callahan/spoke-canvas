package io.github.jeremiahcallahan.spokecanvas

import android.content.Context
import androidx.core.content.edit
import io.github.jeremiahcallahan.spokecanvas.core.AlbumStore
import io.github.jeremiahcallahan.spokecanvas.core.PairedLight
import io.github.jeremiahcallahan.spokecanvas.core.ResourceLabelStore
import io.github.jeremiahcallahan.spokecanvas.core.WheelAlbum
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlotStore
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import org.json.JSONArray
import org.json.JSONObject

/**
 * Private SharedPreferences persistence for Front & Rear paired wheel lights.
 */
class SharedPrefsWheelStore(context: Context) : WheelSlotStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadAll(): Map<WheelSlot, PairedLight> {
        val out = mutableMapOf<WheelSlot, PairedLight>()
        for (slot in WheelSlot.entries) {
            val address = prefs.getString(keyAddress(slot), null) ?: continue
            val name = prefs.getString(keyName(slot), address) ?: address
            out[slot] = PairedLight(slot = slot, address = address, displayName = name)
        }
        return out
    }

    override fun save(light: PairedLight) {
        prefs.edit {
            putString(keyAddress(light.slot), light.address)
            putString(keyName(light.slot), light.displayName)
        }
    }

    override fun remove(slot: WheelSlot) {
        prefs.edit {
            remove(keyAddress(slot))
            remove(keyName(slot))
        }
    }

    private fun keyAddress(slot: WheelSlot): String = "slot_${slot.name}_address"
    private fun keyName(slot: WheelSlot): String = "slot_${slot.name}_name"

    companion object {
        private const val PREFS_NAME = "spokecanvas_wheel_slots"
    }
}

/**
 * Private SharedPreferences persistence for local named albums / playlists (Feature #21).
 */
class SharedPrefsAlbumStore(context: Context) : AlbumStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadAll(): List<WheelAlbum> {
        val raw = prefs.getString(KEY_ALBUMS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val presetsArr = obj.getJSONArray("presetIds")
                    val presets = List(presetsArr.length()) { idx -> presetsArr.getString(idx) }
                    add(WheelAlbum.create(obj.getString("id"), obj.getString("name"), presets))
                }
            }
        }.getOrDefault(emptyList())
    }

    override fun save(album: WheelAlbum) {
        val updated = loadAll().filterNot { it.id == album.id } + album
        writeAll(updated)
    }

    override fun delete(albumId: String) {
        val updated = loadAll().filterNot { it.id == albumId }
        writeAll(updated)
    }

    private fun writeAll(albums: List<WheelAlbum>) {
        val arr = JSONArray()
        for (album in albums) {
            val obj = JSONObject()
                .put("id", album.id)
                .put("name", album.name)
                .put("presetIds", JSONArray(album.presetIds))
            arr.put(obj)
        }
        prefs.edit { putString(KEY_ALBUMS, arr.toString()) }
    }

    companion object {
        private const val PREFS_NAME = "spokecanvas_albums"
        private const val KEY_ALBUMS = "albums_json"
    }
}

/**
 * Private SharedPreferences registry remembering friendly titles for uploaded 32-byte ResourceIds.
 */
class SharedPrefsResourceLabelStore(context: Context) : ResourceLabelStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadAll(): Map<String, String> =
        prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    override fun saveLabel(resourceId: ResourceId, label: String) {
        prefs.edit { putString(resourceId.hex, label) }
    }

    companion object {
        private const val PREFS_NAME = "spokecanvas_resource_labels"
    }
}
