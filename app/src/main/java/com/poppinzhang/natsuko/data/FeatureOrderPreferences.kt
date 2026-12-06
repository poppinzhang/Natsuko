package com.poppinzhang.natsuko.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.FeatureOrder

class FeatureOrderPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("home_features", Context.MODE_PRIVATE)

    fun read(): List<Feature> {
        val saved = try {
            preferences.getString("order", null)
        } catch (_: ClassCastException) {
            null
        }
        if (saved == null) return FeatureOrder.default
        return if (saved.startsWith(ORDER_PREFIX)) {
            FeatureOrder.restore(saved.removePrefix(ORDER_PREFIX).split(','))
        } else {
            FeatureOrder.restoreLegacy(saved.split(','))
        }
    }

    fun write(order: List<Feature>): List<Feature> {
        val normalized = FeatureOrder.restore(order.map(Feature::name))
        // Clearing the default lets a later upgrade apply its own default.
        preferences.edit {
            if (normalized == FeatureOrder.default) {
                remove("order")
            } else {
                putString("order", normalized.joinToString(",", prefix = ORDER_PREFIX) { it.name })
            }
        }
        return normalized
    }

    /** Retain the subscription, then invoke it when the observer is no longer needed. */
    fun observe(onChanged: (List<Feature>) -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "order" || key == null) onChanged(read())
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        return { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}

// A user can recreate an old default deliberately after upgrading.
private const val ORDER_PREFIX = "v2:"
