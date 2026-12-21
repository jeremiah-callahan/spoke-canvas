package io.github.jeremiahcallahan.spokecanvas

import android.content.Context
import androidx.core.content.edit
import io.github.jeremiahcallahan.spokecanvas.core.PairedLight
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlotStore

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
