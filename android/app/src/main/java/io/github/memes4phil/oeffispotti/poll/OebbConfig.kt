package io.github.memes4phil.oeffispotti.poll

import android.content.SharedPreferences

/** The three request values that the ÖBB web app ships in its config file. */
data class OebbConfig(val aid: String, val ver: String, val ext: String)

interface OebbConfigStore {
    fun load(): OebbConfig?
    fun save(config: OebbConfig)
}

/**
 * Reads aid, ver and ext from hafas_webapp_config.js under the [Gates.OEBB_CONFIG] key (once per 24 h).
 * The last live values are cached; [FALLBACK] is used until the first successful read.
 */
class OebbConfigSource(
    private val http: GatedHttp,
    private val store: OebbConfigStore,
    /** Called when live values differ from [FALLBACK]; [diff] names the fields. */
    private val onDiff: (diff: List<String>, live: OebbConfig) -> Unit = { _, _ -> },
    private val url: String = URL,
) {
    @Volatile
    private var live: OebbConfig? = store.load()

    fun current(): OebbConfig = live ?: FALLBACK

    /** Never waits for the gate: skipped unless the 24 h have passed. */
    suspend fun refresh(): Gated<OebbConfig> {
        val call = http.call(Gates.OEBB_CONFIG, 0, { HttpReq(url) }) { read(it) }
        val fresh = (call.outcome as? Outcome.Ok)?.value ?: return call
        live = fresh
        store.save(fresh)
        val diff = buildList {
            if (fresh.aid != FALLBACK.aid) add("aid")
            if (fresh.ver != FALLBACK.ver) add("ver")
            if (fresh.ext != FALLBACK.ext) add("ext")
        }
        if (diff.isNotEmpty()) onDiff(diff, fresh)
        return call
    }

    companion object {
        const val URL = "https://fahrplan.oebb.at/webapp/js/hafas_webapp_config.js"

        /**
         * Values of the config file as recorded on 2026-12-12. They are the client id and protocol version
         * that the ÖBB web app sends with every request, served to every browser; not message content.
         */
        val FALLBACK = OebbConfig(aid = "5vHavmuWPWIfetEe", ver = "1.88", ext = "OEBB.14")

        private val AID = Regex("""["']?aid["']?\s*:\s*["']([A-Za-z0-9]{8,})["']""")
        private val VER = Regex("""["']?hciVersion["']?\s*:\s*["']([0-9.]+)["']""")
        private val EXT = Regex("""["']?hciExt["']?\s*:\s*["']([A-Za-z0-9._-]+)["']""")

        /** Refused tokens: http_<status>, no_keys. The body is never kept. */
        internal fun read(res: HttpRes): Outcome<OebbConfig> = when (res) {
            is HttpRes.NoAnswer -> Outcome.Failed(res.kind, res.timeout)
            is HttpRes.Answer -> {
                val aid = AID.find(res.body)?.groupValues?.get(1)
                val ver = VER.find(res.body)?.groupValues?.get(1)
                val ext = EXT.find(res.body)?.groupValues?.get(1)
                when {
                    res.code != 200 -> Outcome.Refused("http_${res.code}", res.code, res.bytes)
                    aid == null || ver == null || ext == null -> Outcome.Refused("no_keys", res.code, res.bytes)
                    else -> Outcome.Ok(OebbConfig(aid, ver, ext))
                }
            }
        }
    }
}

class PrefsOebbConfigStore(private val prefs: SharedPreferences) : OebbConfigStore {
    override fun load(): OebbConfig? {
        val aid = prefs.getString("aid", null) ?: return null
        val ver = prefs.getString("ver", null) ?: return null
        val ext = prefs.getString("ext", null) ?: return null
        return OebbConfig(aid, ver, ext)
    }

    override fun save(config: OebbConfig) {
        prefs.edit().putString("aid", config.aid).putString("ver", config.ver).putString("ext", config.ext).apply()
    }
}
