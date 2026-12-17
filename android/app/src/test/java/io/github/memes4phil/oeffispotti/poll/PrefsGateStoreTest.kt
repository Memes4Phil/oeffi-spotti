package io.github.memes4phil.oeffispotti.poll

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the gates keep on the phone, entry by entry: an update of the app must read what the old version wrote. */
class PrefsGateStoreTest {
    private val entries = HashMap<String, String>()

    /** Preferences with the three calls the store uses. */
    private val prefs = fake<SharedPreferences> { name, args ->
        when (name) {
            "getString" -> entries[args[0]] ?: args[1]
            "edit" -> editor
            else -> error(name)
        }
    }
    private val editor: SharedPreferences.Editor by lazy {
        fake { name, args ->
            when (name) {
                "putString" -> editor.also { entries[args[0] as String] = args[1] as String }
                "commit" -> true
                else -> error(name)
            }
        }
    }

    private inline fun <reified T> fake(crossinline call: (String, List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> call(method.name, args.orEmpty().toList()) } as T

    private val store = PrefsGateStore(prefs)

    @Test
    fun anOldStampReadsAsItWas() {
        entries["wl"] = "7|1234|5678|3"
        assertEquals(GateStamp(7, 1234, 5678, 3), store.load("wl"))
        entries["wl"] = "7|1234|5678"
        assertNull(store.load("wl"))
        assertNull(store.load("oebb:HimSearch"))
    }

    @Test
    fun theStampKeepsItsFormAndTheServicesStandBesideIt() {
        val stamp = GateStamp(7, 1234, 5678, 1, mapOf("list" to 3, "departures" to 0))
        store.commit("wl", stamp)
        assertEquals("7|1234|5678|1", entries["wl"])
        assertEquals(stamp, store.load("wl"))
        store.commit("oebb:HimSearch", GateStamp(7, 1, 2, 0))
        assertEquals(setOf("wl", "wl:services", "oebb:HimSearch"), entries.keys)
        entries["wl:services"] = "list=x|=|departures=2|"
        assertEquals(mapOf("departures" to 2), store.load("wl")!!.services)
    }
}
