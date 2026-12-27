package io.github.xdr.cainiaopackages

import java.util.Locale

/** Merge copies for display. The per-account files always contain the original records. */
object ParcelMerger {
    private val shops = setOf("拼多多","小米商城","华为商城","丰巢快递","京东","京东商城")
    private fun generic(title: String) = title.isBlank() || title.startsWith("顺丰 尾号 ") ||
        title.startsWith("京东快递 尾号 ") || title.startsWith("尾号 ") ||
        title.endsWith("的包裹") || title in setOf("拼多多订单","小米商城订单","华为商城订单","京东订单","驿站的包裹")

    private fun combine(a: Parcel, b: Parcel): Parcel {
        val winner = when {
            a.signed -> a
            b.signed -> b
            a.arrived -> a
            b.arrived -> b
            b.delivering && !a.delivering -> b
            a.status.isBlank() -> b
            else -> a
        }
        val signed = winner.signed
        val pickup = if (signed) "" else first(a.pickup, b.pickup)
        val product = if (generic(a.title) && !generic(b.title)) b else a
        val platform = if (a.source.isBlank() || a.source == "GENERAL_RECEIVER") b else a
        return a.copy(
            mailNo=first(a.mailNo,b.mailNo), channels=a.channels + b.channels,
            orderId=if (a.orderId.startsWith("fc:")) first(b.orderId,a.orderId) else first(a.orderId,b.orderId),
            company=if (a.company in shops && b.company.isNotBlank() && b.company !in shops) b.company else first(a.company,b.company),
            title=first(product.title,b.title), image=first(product.image,a.image,b.image),
            logoUrl=first(a.logoUrl,b.logoUrl),
            shop=first(a.shop,b.shop), quantity=maxOf(a.quantity,b.quantity),
            status=winner.status, statusCode=winner.statusCode, pickup=pickup,
            codeHidden=!signed && pickup.isBlank() && (a.codeHidden || b.codeHidden),
            station=first(a.station,b.station), stationAddress=first(a.stationAddress,b.stationAddress),
            boxSpot=first(a.boxSpot,b.boxSpot), stationPhone=first(a.stationPhone,b.stationPhone),
            coordinate=first(a.coordinate,b.coordinate), stationCoordinate=first(a.stationCoordinate,b.stationCoordinate),
            receiver=first(a.receiver,b.receiver), phone=first(a.phone,b.phone), remark=first(a.remark,b.remark),
            relation=if (a.friend || b.friend) "1" else first(a.relation,b.relation),
            route=first(a.route,b.route), address=first(a.address,b.address), officeTime=first(a.officeTime,b.officeTime),
            sender=first(a.sender,b.sender), courier=first(a.courier,b.courier), courierPhone=first(a.courierPhone,b.courierPhone),
            createdAt=first(a.createdAt,b.createdAt), consignAt=first(a.consignAt,b.consignAt),
            latest=first(winner.latest,a.latest,b.latest), updated=maxOf(a.updated,b.updated),
            signedAt=maxOf(a.signedAt,b.signedAt), eta=if (signed || winner.arrived) "" else first(a.eta,b.eta),
            source=first(platform.source,a.source,b.source), sourceName=first(platform.sourceName,a.sourceName,b.sourceName)
        )
    }

    fun merge(parcels: List<Parcel>): List<Parcel> {
        // Resolve order-only rows before folding so a later waybill can bridge two earlier rows.
        val bills = mutableMapOf<Pair<String,Boolean>,MutableSet<String>>()
        fun order(p: Parcel) = p.orderId.lowercase(Locale.ROOT) to p.sent
        for (p in parcels) if (p.orderId.isNotBlank() && p.mailNo.isNotBlank())
            bills.getOrPut(order(p)) { mutableSetOf() }.add(p.id)
        val out = linkedMapOf<String,Parcel>()
        val lockers = mutableListOf<Parcel>()
        for (p in parcels) {
            if (p.mailNo.isBlank() && p.orderId.isBlank()) continue
            if (p.channels == setOf(Channel.FC) && p.mailNo.isBlank()) {
                lockers.add(p)
                continue
            }
            val key = if (p.mailNo.isNotBlank()) p.id else bills[order(p)]?.singleOrNull() ?: p.id.lowercase(Locale.ROOT)
            out[key] = out[key]?.let { combine(it,p) } ?: p
        }
        // A pickup code is local to a station. Ambiguous matches must remain separate.
        val candidates = out.filterValues { !it.sent && it.arrived && it.pickup.isNotBlank() && Channel.FC !in it.channels }
            .entries.groupBy { AccountPolicy.normalized(it.value.pickup) }
        val codes = lockers.groupingBy { AccountPolicy.normalized(it.pickup) }.eachCount()
        for (p in lockers) {
            val code = AccountPolicy.normalized(p.pickup)
            val key = if (codes[code] == 1) candidates[code]?.singleOrNull()?.key ?: p.id else p.id
            out[key] = out[key]?.let { combine(it,p) } ?: p
        }
        return out.values.toList()
    }
}
