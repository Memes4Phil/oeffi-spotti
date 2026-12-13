package io.github.memes4phil.oeffispotti.core.engine

import io.github.memes4phil.oeffispotti.core.model.Kind
import io.github.memes4phil.oeffispotti.core.model.PartType
import io.github.memes4phil.oeffispotti.core.model.SourceId
import io.github.memes4phil.oeffispotti.core.source.RawCategory
import io.github.memes4phil.oeffispotti.core.source.RawItem
import io.github.memes4phil.oeffispotti.core.source.text
import io.github.memes4phil.oeffispotti.core.text.Normalize

/**
 * Where one raw item belongs. The key is a pure function of the item's own fields; time and
 * relatedLines are never part of it.
 */
data class PartRef(
    val key: String,
    val type: PartType,
    /** ROOT | FOLLOW_UP | COPY | DEVICE | MESSAGE. */
    val role: String,
    /** Follow-up number, 0 otherwise. */
    val n: Int = 0,
    /** Display copies named R<stopId>-<lineId>: the line id (0 = no line in the name). */
    val lineId: Int? = null,
    val stopId: Int? = null,
    /** Devices: LIFT or ESCALATOR. */
    val kind: Kind? = null,
    /** parent_mismatch, kurz_name_shape or unknown_category. */
    val anomaly: String? = null,
)

/** Rules W1 to W3 and O1. */
object PartKeys {
    const val ROLE_ROOT = "ROOT"
    const val ROLE_FOLLOW_UP = "FOLLOW_UP"
    const val ROLE_COPY = "COPY"
    const val ROLE_DEVICE = "DEVICE"
    const val ROLE_MESSAGE = "MESSAGE"

    private val FOLLOW_UP = Regex("^-F([0-9]+)$")
    private val STOP_LINE = Regex("^R([0-9]+)-([0-9]+)$")
    private val STOP_ONLY = Regex("^S([0-9]+)$")
    private val HIM_FREETEXT = Regex("^HIM_FREETEXT_([0-9]+)$")

    fun of(item: RawItem): PartRef {
        if (item.source == SourceId.OEBB) {
            val number = HIM_FREETEXT.find(item.rawId)?.groupValues?.get(1)
            return PartRef("oebb:him:" + (number ?: item.rawId), PartType.HIM, ROLE_MESSAGE)
        }
        val name = item.rawId
        return when (item.category) {
            RawCategory.MESSAGE -> message(name, item.json["parentName"].text())
            RawCategory.DISPLAY -> display(name, item.json["title"].text())
            RawCategory.LIFT -> PartRef("wl:lift:$name", PartType.DEVICE, ROLE_DEVICE, kind = Kind.LIFT)
            RawCategory.ESCALATOR -> PartRef("wl:esc:$name", PartType.DEVICE, ROLE_DEVICE, kind = Kind.ESCALATOR)
            else -> PartRef("wl:other:$name", PartType.DEVICE, ROLE_DEVICE, kind = Kind.STOP, anomaly = "unknown_category")
        }
    }

    /** W1: one part per message chain; the root is the parent name, a follow-up is "<root>-F<n>". */
    private fun message(name: String, parentName: String?): PartRef {
        val root = if (parentName.isNullOrEmpty()) name else parentName
        if (name == root) return PartRef("wl:lang:$root", PartType.MESSAGE, ROLE_ROOT)
        val n = if (name.startsWith(root)) FOLLOW_UP.find(name.substring(root.length))?.groupValues?.get(1)?.toIntOrNull() else null
        // Any other shape: the item is its own root.
        if (n == null) return PartRef("wl:lang:$name", PartType.MESSAGE, ROLE_ROOT, anomaly = "parent_mismatch")
        return PartRef("wl:lang:$root", PartType.MESSAGE, if (n == 0) ROLE_ROOT else ROLE_FOLLOW_UP, n)
    }

    /** W2: all per-stop copies with the same text on the same line are one part. */
    private fun display(name: String, title: String?): PartRef {
        val hash = Normalize.textHash(title)
        STOP_LINE.find(name)?.let { m ->
            val line = m.groupValues[2]
            return PartRef("wl:kurz:$line:$hash", PartType.DISPLAY, ROLE_COPY, lineId = line.toIntOrNull(), stopId = m.groupValues[1].toIntOrNull())
        }
        STOP_ONLY.find(name)?.let { m ->
            return PartRef("wl:kurz:S:$hash", PartType.DISPLAY, ROLE_COPY, stopId = m.groupValues[1].toIntOrNull())
        }
        return PartRef("wl:kurz:raw:$name", PartType.DISPLAY, ROLE_COPY, anomaly = "kurz_name_shape")
    }
}
