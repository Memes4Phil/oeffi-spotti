package io.github.memes4phil.oeffispotti.poll

import io.github.memes4phil.oeffispotti.core.source.SourceAnswer
import io.github.memes4phil.oeffispotti.core.source.WlAdapter

/**
 * Wiener Linien trafficInfoList with all four categories in one GET.
 * Healthy: HTTP 200, a JSON object, message.messageCode == 1 and a data object.
 * Identity of an item: its name.
 */
class WlTrafficInfoSource(private val http: GatedHttp, private val url: String = URL) : Source {
    override val name: String = "wl"
    override val gateKey: String = Gates.WL

    override fun alertText(item: Item): String = item.title

    override fun nextAllowedWall(): Long = http.gate(gateKey).nextAllowedWall()

    override suspend fun fetch(maxWaitMs: Long, peerOk: Boolean): Gated<Fetched> =
        http.call(gateKey, maxWaitMs, { HttpReq(url) }) { read(it) }

    companion object {
        const val URL = "https://www.wienerlinien.at/ogd_realtime/trafficInfoList" +
            "?name=stoerunglang&name=stoerungkurz&name=aufzugsinfo&name=fahrtreppeninfo"

        /** Refused tokens: http_<status>, non_json, mc_<messageCode>, no_data. */
        internal fun read(res: HttpRes): Outcome<Fetched> = when (res) {
            is HttpRes.NoAnswer -> Outcome.Failed(res.kind, res.timeout)
            is HttpRes.Answer -> readAnswer(res)
        }

        /** The answer is classified by [WlAdapter]; this source only adds the transport facts. */
        private fun readAnswer(res: HttpRes.Answer): Outcome<Fetched> = when (val answer = WlAdapter.read(res.code, res.body)) {
            is SourceAnswer.Refused -> Outcome.Refused(answer.why, res.code, res.bytes, res.body)
            is SourceAnswer.Ok -> {
                val items = answer.items.map { Item(it.rawId, it.json["title"].text() ?: it.rawId) }
                Outcome.Ok(Fetched(items, res.body, res.code, res.bytes, answer))
            }
        }
    }
}
