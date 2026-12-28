package com.example.eslschrijver.ble

/** Wat er met één tag gebeurt tijdens de lopende of laatste opdracht. */
data class TagProgress(val kind: Kind, val text: String, val percent: Int? = null) {
    enum class Kind { BUSY, LIT, DONE, FAILED }
}

/** Telt de voortgang van alle tags van één opdracht bij elkaar op. */
data class TagSummary(val total: Int, val busy: Int, val lit: Int, val done: Int, val failed: Int, val percent: Int?) {
    companion object {
        fun of(tags: Collection<TagProgress>): TagSummary {
            fun count(kind: TagProgress.Kind) = tags.count { it.kind == kind }
            val sum = tags.sumOf { if (it.kind == TagProgress.Kind.BUSY) it.percent ?: 0 else 100 }
            return TagSummary(
                total = tags.size,
                busy = count(TagProgress.Kind.BUSY),
                lit = count(TagProgress.Kind.LIT),
                done = count(TagProgress.Kind.DONE),
                failed = count(TagProgress.Kind.FAILED),
                percent = if (sum == 0) null else sum / tags.size,
            )
        }
    }
}