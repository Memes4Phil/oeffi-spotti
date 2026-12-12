package io.github.memes4phil.oeffispotti.poll

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * ÖBB HimSearch: one POST to /gate with the field set of the recorded request.
 * Healthy: HTTP 200, top-level err "OK" and svcResL[0].err "OK".
 * Identity of a message: its hid. Message text is used for the alert only and is never logged.
 */
class OebbHimSource(
    private val http: GatedHttp,
    private val clock: Clock,
    private val config: () -> OebbConfig = { OebbConfigSource.FALLBACK },
    private val url: String = URL,
) : Source {
    override val name: String = "oebb"
    override val gateKey: String = Gates.OEBB_HIM

    override fun alertText(item: Item): String = "ÖBB: ${item.title}"

    override fun nextAllowedWall(): Long = http.gate(gateKey).nextAllowedWall()

    override suspend fun fetch(maxWaitMs: Long, peerOk: Boolean): Gated<Fetched> =
        http.call(gateKey, maxWaitMs, { HttpReq(url, body(config(), clock.wall())) }) { read(it, peerOk) }

    companion object {
        const val URL = "https://fahrplan.oebb.at/gate"
        private val VIENNA: ZoneId = ZoneId.of("Europe/Vienna")
        private val DATE = DateTimeFormatter.ofPattern("uuuuMMdd")
        private val TIME = DateTimeFormatter.ofPattern("HHmmss")

        /** dateB, timeB and dateE are Vienna local time: from now until the end of today. */
        internal fun body(config: OebbConfig, wallMs: Long): String {
            val now = Instant.ofEpochMilli(wallMs).atZone(VIENNA)
            val date = DATE.format(now)
            return buildJsonObject {
                put("id", "1")
                put("ver", config.ver)
                put("ext", config.ext)
                put("lang", "deu")
                putJsonObject("auth") {
                    put("type", "AID")
                    put("aid", config.aid)
                }
                putJsonObject("client") {
                    put("id", "OEBB")
                    put("type", "WEB")
                    put("name", "webapp")
                    put("l", "vs_webapp")
                }
                put("formatted", false)
                putJsonArray("svcReqL") {
                    addJsonObject {
                        put("meth", "HimSearch")
                        put("id", "1|1|")
                        putJsonObject("req") {
                            putJsonArray("himFltrL") {
                                addJsonObject {
                                    put("type", "CH")
                                    put("mode", "INC")
                                    put("value", "MAP_CUSTOMER")
                                }
                            }
                            put("maxNum", 100)
                            put("dateB", date)
                            put("timeB", TIME.format(now))
                            put("dateE", date)
                        }
                    }
                }
            }.toString()
        }

        /**
         * Refused tokens: timeout_wl_ok, http_<status>, non_json, err_<code>, no_svc, svc_<code>.
         * Only error codes are kept, never errTxt.
         */
        internal fun read(res: HttpRes, peerOk: Boolean): Outcome<Fetched> = when (res) {
            // Wiener Linien answered a moment ago, so the network is fine: read the silence as a refusal.
            is HttpRes.NoAnswer -> if (res.timeout && peerOk) Outcome.Refused("timeout_wl_ok") else Outcome.Failed(res.kind, res.timeout)
            is HttpRes.Answer -> readAnswer(res)
        }

        private fun readAnswer(res: HttpRes.Answer): Outcome<Fetched> {
            fun refused(why: String) = Outcome.Refused(why, res.code, res.bytes, res.body)
            if (res.code != 200) return refused("http_${res.code}")
            val root = parseObject(res.body) ?: return refused("non_json")
            val err = root["err"].text()
            if (err != "OK") return refused("err_${token(err)}")
            val service = root["svcResL"].list().firstOrNull().obj() ?: return refused("no_svc")
            val serviceErr = service["err"].text()
            if (serviceErr != "OK") return refused("svc_${token(serviceErr)}")
            val items = service["res"].obj()?.get("msgL").list().mapNotNull { element ->
                val message = element.obj() ?: return@mapNotNull null
                val hid = message["hid"].text()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Item(hid, message["head"].text().orEmpty())
            }
            return Outcome.Ok(Fetched(items.distinctBy { it.id }, res.body, res.code, res.bytes))
        }
    }
}
