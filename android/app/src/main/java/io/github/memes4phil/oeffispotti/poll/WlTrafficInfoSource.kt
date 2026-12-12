package io.github.memes4phil.oeffispotti.poll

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

        private fun readAnswer(res: HttpRes.Answer): Outcome<Fetched> {
            fun refused(why: String) = Outcome.Refused(why, res.code, res.bytes, res.body)
            if (res.code != 200) return refused("http_${res.code}")
            val root = parseObject(res.body) ?: return refused("non_json")
            val code = root["message"].obj()?.get("messageCode").text()
            if (code?.toIntOrNull() != 1) return refused("mc_${token(code)}")
            val data = root["data"].obj() ?: return refused("no_data")
            val items = data["trafficInfos"].list().mapNotNull { element ->
                val info = element.obj() ?: return@mapNotNull null
                val name = info["name"].text()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Item(name, info["title"].text() ?: name)
            }
            return Outcome.Ok(Fetched(items.distinctBy { it.id }, res.body, res.code, res.bytes))
        }
    }
}
