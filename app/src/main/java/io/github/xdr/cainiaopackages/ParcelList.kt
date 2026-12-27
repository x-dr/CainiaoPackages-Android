package io.github.xdr.cainiaopackages

internal enum class Tab(val label: String) {
    ACTIVE("进行中"), ALL("全部"), READY("待取"), TRANSIT("运输"), SIGNED("签收"), FRIEND("亲友"), SENT("寄件"), MANUAL("手动")
}

internal class ParcelList(snapshot: Snapshot?, search: String, filters: Filters, channel: Channel?, groupStations: Boolean) {
    private val keyword = search.trim()
    private val archived = snapshot?.archived.orEmpty().mapTo(hashSetOf(), AccountPolicy::normalized)
    val searched = snapshot?.parcels.orEmpty().filter { p ->
        !(p.signed && (AccountPolicy.normalized(p.id) in archived ||
            (p.mailNo.isNotBlank() && AccountPolicy.normalized(p.mailNo) in archived))) &&
            (keyword.isEmpty() || p.searchable.any { it.contains(keyword,true) } ||
                snapshot?.notes?.get(p.id).orEmpty().contains(keyword,true))
    }
    val options = searched.filter { channel == null || channel in it.channels }
    private val filtered = searched.filter(filters::matches)
    private val scoped = filtered.filter { channel == null || channel in it.channels }
    private val received = scoped.filterNot { it.sent }.sortedByDescending { it.updated }
    private val ready = received.filter { it.arrived }
    private val delivering = received.filter { it.delivering }
    private val transit = received.filter { !it.signed && !it.arrived && !it.delivering }
    private val signed = received.filter { it.signed }.sortedByDescending { it.signedSortKey }
    private val sent = scoped.filter { it.sent }.sortedByDescending { maxOf(it.updated,it.consignAt) }
    private val friends = received.filter { it.friend }.sortedWith(compareBy<Parcel> { it.signed }.thenByDescending { it.signedSortKey })
    private val pickup = if (groupStations) ready.groupBy { it.station.ifBlank { "未识别驿站" } }.toSortedMap().toList()
        else listOf("待取件" to ready)
    private val onRoad = listOf("派送中" to delivering, "运输中" to transit)
    val manual = snapshot?.manual.orEmpty().filter {
        keyword.isEmpty() || listOf(it.mailNo,it.trace.company,it.trace.status).any { v -> v.contains(keyword,true) }
    }
    fun groups(tab: Tab): List<Pair<String,List<Parcel>>> = when (tab) {
        Tab.ACTIVE -> pickup + onRoad
        Tab.ALL -> pickup + onRoad + listOf("已签收" to signed,"我寄出的" to sent)
        Tab.READY -> pickup
        Tab.TRANSIT -> onRoad
        Tab.SIGNED -> listOf("" to signed)
        Tab.FRIEND -> listOf("" to friends)
        Tab.SENT -> listOf("" to sent)
        Tab.MANUAL -> emptyList()
    }.filter { it.second.isNotEmpty() }

    fun count(tab: Tab) = if (tab == Tab.MANUAL) manual.size else groups(tab).sumOf { it.second.size }

    // Channel totals reflect the active category, before applying the channel selection.
    fun channelCounts(tab: Tab): Map<Channel?,Int> {
        val counts = mutableMapOf<Channel?,Int>()
        for (p in filtered) {
            val matches = when (tab) {
                Tab.ALL -> true
                Tab.ACTIVE -> !p.sent && !p.signed
                Tab.READY -> !p.sent && p.arrived
                Tab.TRANSIT -> !p.sent && !p.signed && !p.arrived
                Tab.SIGNED -> !p.sent && p.signed
                Tab.FRIEND -> !p.sent && p.friend
                Tab.SENT -> p.sent
                Tab.MANUAL -> false
            }
            if (matches) {
                counts[null] = counts.getOrDefault(null,0) + 1
                p.channels.forEach { counts[it] = counts.getOrDefault(it,0) + 1 }
            }
        }
        return counts
    }
}
