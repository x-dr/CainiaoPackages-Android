package io.github.xdr.cainiaopackages

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun Pill(text: String, color: Color = LocalParcelColors.current.brand) {
    ParcelBadge(text, color)
}

@Composable
internal fun ParcelImage(p: Parcel, size: Int = 56) {
    val context = LocalContext.current
    val colors = LocalParcelColors.current
    val photo = remember(p.image) { ParcelParser.safeImage(p.image) }
    val logo = remember(p.logoUrl) { ParcelParser.safeImage(p.logoUrl) }
    val hasPhoto = photo.isNotEmpty()
    val url = if (hasPhoto) photo else logo
    val corner = if (size >= 50) 13.dp else 10.dp
    val accent = colors.statusColor(p)
    val request = remember(context, url, size) {
        if (url.isEmpty()) null
        else coil.request.ImageRequest.Builder(context)
            .data(url)
            .size(if (size <= 40) 120 else 220)
            .crossfade(false)
            .build()
    }
    Surface(
        modifier = Modifier.size(size.dp),
        shape = RoundedCornerShape(corner),
        color = when {
            hasPhoto -> colors.muted
            url.isNotEmpty() -> Color.White
            else -> accent.copy(alpha = if (p.signed) 0.08f else 0.11f)
        },
        border = BorderStroke(0.75.dp, colors.cardBorder)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    modifier = if (hasPhoto) Modifier.fillMaxSize()
                    else Modifier.fillMaxSize().padding(if (size >= 50) 6.dp else 4.dp),
                    contentScale = if (hasPhoto) ContentScale.Crop else ContentScale.Fit
                )
            } else {
                Text(
                    p.company.take(2).ifBlank { "包裹" },
                    style = if (size >= 50) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = accent
                )
            }
        }
    }
}

@Composable
internal fun Meta(text: String) {
    if (text.isNotBlank()) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = LocalParcelColors.current.textSecondary)
    }
}

@Composable
internal fun PickupCard(
    p: Parcel,
    enabled: Boolean = true,
    stationOverride: String = "",
    stationAddressOverride: String = "",
    pickupOverride: String = "",
    large: Boolean = false,
    onCopied: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = LocalParcelColors.current
    val code = p.pickup.ifBlank { pickupOverride }
    val station = p.station.ifBlank { stationOverride }
    val stationAddr = p.stationAddress.ifBlank { stationAddressOverride }
    val stationLine = listOf(station, p.boxSpot).filter { it.isNotBlank() }.joinToString(" · ")
    if (p.sent || p.signed) return

    if (code.isNotBlank()) {
        val copyAction: () -> Unit = {
            copy(context, code)
            onCopied?.invoke("已复制取件码 $code")
        }
        Surface(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = colors.statusReadySurface,
            border = BorderStroke(0.85.dp, colors.statusReadyBorder)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (enabled) Modifier.clickable(onClickLabel = "复制取件码 $code", onClick = copyAction) else Modifier)
                    .padding(horizontal = 12.dp, vertical = if (large) 14.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("取件码", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.statusReady)
                        Text(
                            code,
                            style = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = colors.statusReady
                        )
                        if (!large && stationLine.isNotBlank()) {
                            Text(stationLine, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (enabled) {
                        InlineCopyButton(value = code, tint = colors.statusReady, onCopied = { onCopied?.invoke("已复制取件码 $code") })
                    }
                }
                if (large && (stationLine.isNotBlank() || stationAddr.isNotBlank() || p.officeTime.isNotBlank())) {
                    HorizontalDivider(color = colors.statusReadyBorder)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (stationLine.isNotBlank()) {
                            Text(stationLine, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }
                        if (stationAddr.isNotBlank()) Meta(stationAddr)
                        if (p.officeTime.isNotBlank()) Meta("营业时间：" + p.officeTime)
                    }
                }
            }
        }
    } else if (p.codeHidden || (large && stationLine.isNotBlank())) {
        Surface(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = colors.statusAmberSurface,
            border = BorderStroke(0.75.dp, colors.statusAmberBorder)
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (p.codeHidden) {
                    Text(
                        "已到站 · 取件码见短信或菜鸟 App",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.statusAmber
                    )
                }
                if (stationLine.isNotBlank()) {
                    Text(stationLine, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (large && stationAddr.isNotBlank()) Meta(stationAddr)
                if (large && p.officeTime.isNotBlank()) Meta("营业时间：" + p.officeTime)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ParcelCard(
    p: Parcel,
    onClick: () -> Unit,
    onLong: () -> Unit,
    compact: Boolean = false,
    note: String = "",
    choosing: Boolean = false,
    checked: Boolean = false,
    onCopied: ((String) -> Unit)? = null
) {
    val colors = LocalParcelColors.current
    val readyHighlight = p.arrived && !p.signed
    val borderColor = if (readyHighlight) colors.statusReadyBorder else colors.cardBorder
    val displayTime = ParcelFormatting.shortTimestamp(if (p.signed) p.signedSortKey else p.updated)
    val stationLine = listOf(p.station, p.boxSpot).filter { it.isNotBlank() }.joinToString(" · ")
    val hasPickupTicket = !p.sent && !p.signed && (p.pickup.isNotBlank() || p.codeHidden)
    val sourceMeta = buildList {
        if (p.sourceName.isNotBlank()) add(if (p.sourceName == "末端非淘包裹") "非淘" else p.sourceName)
        if (p.channels.size > 1) add(p.channels.joinToString("+") { it.label })
    }.joinToString(" · ")

    Card(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        border = BorderStroke(if (readyHighlight) 1.dp else 0.75.dp, borderColor)
    ) {
        if (compact && p.signed) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (choosing) Checkbox(checked, { onClick() }, enabled = p.mailNo.isNotBlank())
                ParcelImage(p, 40)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(p.title.ifBlank { p.company.ifBlank { "快递" } + "包裹" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    val metaLine = listOf(p.company, p.displayNumber, displayTime).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(metaLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    if (note.isNotBlank()) {
                        Text("备注 · $note", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = colors.statusAmber)
                    }
                }
                Text("✓", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
            }
        } else {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // 1. Header Bar
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (choosing) Checkbox(checked, { onClick() }, enabled = p.mailNo.isNotBlank())
                    val statusColor = colors.statusColor(p)
                    Box(Modifier.size(7.dp).background(statusColor, CircleShape))
                    Text(
                        ParcelFormatting.statusTitle(p),
                        color = statusColor,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (p.friend) InlineToneTag("亲友", colors.statusFriend)
                    if (p.sent) InlineToneTag("寄件", colors.statusAmber)
                    Spacer(Modifier.weight(1f))
                    if (sourceMeta.isNotBlank()) {
                        Text(sourceMeta, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (displayTime.isNotBlank()) {
                        Text(displayTime, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1)
                    }
                    if (!choosing) {
                        Text("›", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary.copy(alpha = 0.7f))
                    }
                }

                // 2. Identity
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    ParcelImage(p, 56)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            p.title.ifBlank { p.company.ifBlank { "快递" } + "包裹" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        when {
                            p.shop.isNotBlank() -> Meta(p.shop)
                            p.sender.isNotBlank() -> Meta("寄件方：" + p.sender)
                        }
                        val carrierLine = listOf(p.company, p.displayNumber).filter { it.isNotBlank() }.joinToString(" · ")
                        if (carrierLine.isNotBlank()) {
                            Text(
                                carrierLine,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 3. Concealed pickup code strip
                if (!p.sent && !p.signed && p.pickup.isBlank() && p.codeHidden) {
                    PickupCard(p, enabled = false)
                }

                // 4. Personal note strip
                if (note.isNotBlank()) {
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(9.dp), color = colors.statusAmberSurface) {
                        Text(
                            "备注 · $note",
                            Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 5. Latest live tracking update (active parcels only)
                if (p.latest.isNotBlank() && !p.signed) {
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), color = colors.subtleInset) {
                        Text(
                            p.latest,
                            Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }

                // 6. Quiet secondary metadata
                val showStationFooter = stationLine.isNotBlank() && !hasPickupTicket
                if (showStationFooter) Meta("驿站 · $stationLine")
                if (p.route.isNotBlank()) Meta(p.route)
                if (p.recipient.isNotBlank()) Meta("收件人 · ${p.recipient}")
                if (p.eta.isNotBlank() && !p.arrived && !p.signed) Meta("预计送达 · ${p.eta}")

                // 7. Embedded pickup code pass
                if (!p.sent && !p.signed && p.pickup.isNotBlank()) {
                    PickupCard(p, enabled = !choosing, onCopied = onCopied)
                }
            }
        }
    }
}

@Composable
private fun InlineToneTag(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f)) {
        Text(
            text,
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TraceTimeline(nodes: List<TraceNode>, accent: Color = LocalParcelColors.current.brand, onCopy: (String) -> Unit) {
    val colors = LocalParcelColors.current
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        border = BorderStroke(0.75.dp, colors.cardBorder)
    ) {
        Column(Modifier.padding(16.dp)) {
            nodes.forEachIndexed { index, node ->
                key(index, node.time, node.text) {
                    var expanded by remember { mutableStateOf(false) }
                    val isFirst = index == 0
                    val isLast = index == nodes.lastIndex
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.width(22.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                            if (!isLast) {
                                Box(
                                    Modifier
                                        .padding(top = 14.dp)
                                        .width(2.dp)
                                        .fillMaxHeight()
                                        .background(if (isFirst) accent.copy(alpha = 0.32f) else colors.divider)
                                )
                            }
                            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                                if (isFirst) {
                                    Box(Modifier.size(22.dp).background(accent.copy(alpha = 0.18f), CircleShape))
                                    Box(Modifier.size(10.dp).background(accent, CircleShape))
                                } else {
                                    Box(Modifier.size(12.dp).background(colors.card, CircleShape))
                                    Box(Modifier.size(7.dp).background(colors.textSecondary.copy(alpha = 0.45f), CircleShape))
                                }
                            }
                        }
                        Column(
                            Modifier
                                .weight(1f)
                                .combinedClickable(
                                    onClick = { expanded = !expanded },
                                    onLongClick = { onCopy(listOf(node.time, node.text).filter { it.isNotBlank() }.joinToString("\n")) }
                                )
                                .padding(bottom = if (isLast) 2.dp else 16.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (isFirst) {
                                    Text("最新动态", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = accent)
                                }
                                if (node.time.isNotBlank()) Meta(node.time)
                            }
                            Text(
                                node.text,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isFirst) FontWeight.Medium else FontWeight.Normal,
                                color = if (isFirst) colors.textPrimary else colors.textSecondary,
                                maxLines = if (expanded) Int.MAX_VALUE else if (isFirst) 5 else 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (node.text.length > 36 || node.text.contains('\n')) {
                                Text(
                                    if (expanded) "收起" else "展开全文",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.brand
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FieldCard(title: String, fields: List<Pair<String, String>>, onCopy: (String) -> Unit) {
    val colors = LocalParcelColors.current
    if (fields.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ParcelSectionHeader(title = title)
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colors.card),
            border = BorderStroke(0.75.dp, colors.cardBorder)
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                fields.forEachIndexed { index, (label, value) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(onClick = { onCopy(value) }, onLongClick = { onCopy(value) })
                            .padding(vertical = 11.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                        Text(
                            value,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.End
                        )
                    }
                    if (index < fields.lastIndex) HorizontalDivider(color = colors.divider)
                }
            }
        }
    }
}

private sealed class DeliveryEntry {
    data class TextField(val label: String, val value: String) : DeliveryEntry()
    data class ActionField(val label: String, val value: String, val uri: String, val isDial: Boolean) : DeliveryEntry()
}

private fun launchUri(context: Context, uri: String, isDial: Boolean): Boolean {
    val action = if (isDial) Intent.ACTION_DIAL else Intent.ACTION_VIEW
    val intent = Intent(action, uri.toUri())
    return runCatching { context.startActivity(intent) }.isSuccess
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun DetailScreen(original: Parcel, onBack: () -> Unit) {
    val c = LocalContext.current
    val colors = LocalParcelColors.current
    val scope = rememberCoroutineScope()
    var trace by remember(original.id) { mutableStateOf<Trace?>(null) }
    var error by remember(original.id) { mutableStateOf("") }
    var loading by remember(original.id) { mutableStateOf(true) }
    var pulling by remember(original.id) { mutableStateOf(false) }
    var retry by remember(original.id) { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var toastJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) { onDispose { toastJob?.cancel() } }

    fun showToast(msg: String) {
        toast = msg
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(1800)
            toast = null
        }
    }

    LaunchedEffect(original.id, retry) {
        loading = true
        error = ""
        try {
            trace = ParcelRepository.trace(c, original.mailNo, original.channels, force = retry > 0, orderId = original.orderId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = message(e)
        } finally {
            loading = false
            pulling = false
        }
    }

    val p = trace?.shipment?.enrich(original) ?: original
    val sf = trace?.detail
    val rawOrderNumber = p.orderId.takeUnless { it.startsWith("fc:") }.orEmpty().substringAfter(':')
    val displayRoute = p.route.ifBlank { sf?.route.orEmpty() }
    val displayConsignAt = p.consignAt.ifBlank { sf?.consignedAt.orEmpty() }
    val displaySenderAddress = sf?.consignorAddress.orEmpty()
    val displayAddress = p.address.ifBlank { sf?.addresseeAddress.orEmpty() }
    val displayStationAddress = p.stationAddress.ifBlank { sf?.pickupAddress.orEmpty() }
    val displayFeeSummary = sf?.fees.orEmpty()
    val displayCourier = p.courier.ifBlank { sf?.courier.orEmpty() }
    val displayCourierPhone = p.courierPhone.ifBlank { sf?.courierPhone.orEmpty() }
    val copyTrackingValue = p.mailNo.ifBlank { rawOrderNumber }

    val allCopyFields = remember(p, sf) {
        listOf(
            "运单号" to p.mailNo,
            "取件码" to if (p.signed) "" else p.pickup,
            "商品名称" to p.title,
            "店铺名称" to p.shop,
            "订单号" to rawOrderNumber,
            "快递公司" to p.company,
            "收件人" to p.receiver,
            "收件号码" to p.phone,
            "绑定备注" to p.remark,
            "寄件地址" to displaySenderAddress,
            "收件地址" to displayAddress,
            "驿站" to p.station,
            "驿站地址" to displayStationAddress,
            "快递员电话" to displayCourierPhone,
            "驿站电话" to p.stationPhone,
            "费用明细" to displayFeeSummary,
            "最新物流" to p.latest
        ).filter { it.second.isNotBlank() }
    }

    val summaryText = remember(p, sf) {
        listOf(
            "运单号" to p.mailNo,
            "订单号" to rawOrderNumber,
            "快递公司" to p.company,
            "状态" to ParcelFormatting.statusTitle(p),
            "商品" to p.title,
            "店铺" to p.shop,
            "寄件方" to p.sender,
            "来源" to p.sourceName,
            "收件人" to p.receiver,
            "收件号码" to p.phone,
            "绑定备注" to p.remark,
            "线路" to displayRoute,
            "揽收时间" to displayConsignAt,
            "寄件地址" to displaySenderAddress,
            "收件地址" to displayAddress,
            "驿站" to p.station,
            "格口位置" to p.boxSpot,
            "驿站地址" to displayStationAddress,
            "费用明细" to displayFeeSummary,
            "快递员姓名" to displayCourier,
            "快递员电话" to displayCourierPhone,
            "驿站电话" to p.stationPhone,
            "取件码" to if (p.signed) "" else p.pickup,
            "最新物流" to p.latest
        ).filter { it.second.isNotBlank() }.joinToString("\n") { "${it.first}：${it.second}" }
    }

    val infoFields = remember(p, sf) {
        listOf(
            "店铺" to p.shop,
            "订单号" to rawOrderNumber,
            "寄件方" to p.sender,
            "收件人" to p.receiver,
            "绑定备注" to p.remark,
            "收件号码" to p.phone,
            "数据渠道" to p.channels.joinToString("+") { it.label },
            "电商来源" to p.sourceName,
            "商品件数" to if (p.quantity > 0) p.quantity.toString() else "",
            "订单创建时间" to p.createdAt,
            "揽收时间" to displayConsignAt,
            "费用明细" to displayFeeSummary,
            "预计送达" to if (p.signed) "" else p.eta,
            "签收时间" to p.signedAt
        ).filter { it.second.isNotBlank() }
    }

    val courierTel = ParcelFormatting.telUri(displayCourierPhone)
    val stationTel = ParcelFormatting.telUri(p.stationPhone)
    val stationGeo = ParcelFormatting.geoUri(p.stationCoordinate)
    val orderGeo = ParcelFormatting.geoUri(p.coordinate)
    val navGeo = stationGeo ?: orderGeo

    val deliveryEntries = remember(p, sf, courierTel, stationTel, stationGeo, orderGeo) {
        buildList {
            if (p.station.isNotBlank()) add(DeliveryEntry.TextField("驿站", p.station))
            if (p.boxSpot.isNotBlank()) add(DeliveryEntry.TextField("格口位置", p.boxSpot))
            if (displayStationAddress.isNotBlank()) add(DeliveryEntry.TextField("驿站地址", displayStationAddress))
            if (p.officeTime.isNotBlank()) add(DeliveryEntry.TextField("驿站营业", p.officeTime))
            if (displaySenderAddress.isNotBlank()) add(DeliveryEntry.TextField("寄件地址", displaySenderAddress))
            if (displayAddress.isNotBlank()) add(DeliveryEntry.TextField(if (displaySenderAddress.isBlank()) "详细地址" else "收件地址", displayAddress))
            if (displayCourier.isNotBlank()) add(DeliveryEntry.TextField("快递员姓名", displayCourier))
            if (displayCourierPhone.isNotBlank()) {
                if (courierTel != null) add(DeliveryEntry.ActionField("快递员电话", displayCourierPhone, courierTel, isDial = true))
                else add(DeliveryEntry.TextField("快递员电话", displayCourierPhone))
            }
            if (p.stationPhone.isNotBlank()) {
                if (stationTel != null) add(DeliveryEntry.ActionField("驿站电话", p.stationPhone, stationTel, isDial = true))
                else add(DeliveryEntry.TextField("驿站电话", p.stationPhone))
            }
            if (orderGeo != null) add(DeliveryEntry.ActionField("订单关联坐标", p.coordinate, orderGeo, isDial = false))
            if (stationGeo != null) add(DeliveryEntry.ActionField("驿站坐标", p.stationCoordinate, stationGeo, isDial = false))
        }
    }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text("包裹详情", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                actions = {
                    Box {
                        TextButton(onClick = { menuOpen = true }) { Text("复制", fontWeight = FontWeight.SemiBold) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            allCopyFields.forEach { (label, value) ->
                                DropdownMenuItem(
                                    text = { Text("复制$label") },
                                    onClick = {
                                        menuOpen = false
                                        copy(c, value)
                                        showToast("已复制$label")
                                    }
                                )
                            }
                            if (summaryText.isNotBlank()) {
                                HorizontalDivider(color = colors.divider)
                                DropdownMenuItem(
                                    text = { Text("复制包裹摘要", fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        menuOpen = false
                                        copy(c, summaryText)
                                        showToast("已复制包裹摘要")
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            PullToRefreshBox(
                isRefreshing = pulling,
                onRefresh = {
                    if (!loading) {
                        pulling = true
                        retry++
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. Hero Summary Card
                    item(key = "hero") {
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            border = BorderStroke(0.75.dp, colors.cardBorder)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ParcelBadge(ParcelFormatting.statusTitle(p), colors.statusColor(p))
                                    Spacer(Modifier.weight(1f))
                                    if (p.friend) ParcelBadge("亲友件", colors.statusFriend)
                                    if (p.sent) ParcelBadge("寄件", colors.statusAmber)
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                                    ParcelImage(p, 66)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            p.title.ifBlank { p.company.ifBlank { "快递" } + "包裹" },
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (p.company.isNotBlank()) Meta(p.company)
                                        if (p.shop.isNotBlank()) Meta("店铺 · ${p.shop}")
                                    }
                                }

                                if (p.displayNumber.isNotBlank()) {
                                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = colors.subtleInset) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    if (p.mailNo.isBlank()) "订单号" else "运单号",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textSecondary
                                                )
                                                Text(
                                                    p.displayNumber,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold,
                                                    style = MaterialTheme.typography.bodyMedium
                                                )
                                            }
                                            if (copyTrackingValue.isNotBlank()) {
                                                InlineCopyButton(
                                                    value = copyTrackingValue,
                                                    onCopied = { showToast(if (p.mailNo.isBlank()) "已复制订单号" else "已复制运单号") }
                                                )
                                            }
                                        }
                                    }
                                }

                                val endpoints = ParcelFormatting.routeEndpoints(displayRoute)
                                if (endpoints != null) {
                                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = colors.subtleInset) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text("发出地", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                                Text(endpoints.first, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Text("  ──→  ", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = colors.brand)
                                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text("目的地", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                                Text(endpoints.second, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                } else if (displayRoute.isNotBlank()) {
                                    Meta(displayRoute)
                                }

                                HorizontalDivider(color = colors.divider)
                                DeliveryProgress(p)
                                if (p.signed && p.signedSortKey.isNotBlank()) {
                                    Meta("签收时间：" + p.signedSortKey)
                                }
                            }
                        }
                    }

                    // 2. Pickup Pass Card
                    if (!p.sent && !p.signed && (p.pickup.isNotBlank() || p.codeHidden || p.station.isNotBlank())) {
                        item(key = "pickup-pass") {
                            PickupCard(
                                p = p,
                                stationAddressOverride = displayStationAddress,
                                large = true,
                                onCopied = { showToast(it) }
                            )
                        }
                    }

                    // 3. Contextual Quick Actions Strip (dial courier / dial station / map location)
                    if (courierTel != null || stationTel != null || navGeo != null) {
                        item(key = "quick-actions") {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (courierTel != null) {
                                    QuickActionPill(
                                        title = if (displayCourier.isBlank()) "联系快递员" else "致电 $displayCourier",
                                        tint = colors.brand
                                    ) {
                                        if (!launchUri(c, courierTel, isDial = true)) showToast("未找到拨号应用")
                                    }
                                }
                                if (stationTel != null) {
                                    QuickActionPill(title = "联系驿站", tint = colors.statusReady) {
                                        if (!launchUri(c, stationTel, isDial = true)) showToast("未找到拨号应用")
                                    }
                                }
                                if (navGeo != null) {
                                    QuickActionPill(
                                        title = if (stationGeo != null) "驿站位置" else "查看位置",
                                        tint = colors.statusAmber
                                    ) {
                                        if (!launchUri(c, navGeo, isDial = false)) showToast("未找到地图应用")
                                    }
                                }
                            }
                        }
                    }

                    // 4. Logistics Timeline
                    item(key = "timeline") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ParcelSectionHeader(
                                title = "物流轨迹",
                                count = trace?.nodes?.takeIf { it.isNotEmpty() }?.size,
                                accent = colors.statusColor(p)
                            ) {
                                if (!loading) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = colors.brandSoft,
                                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { retry++ }
                                    ) {
                                        Text(
                                            "↻ 刷新",
                                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.brand
                                        )
                                    }
                                }
                            }
                            when {
                                loading && trace?.nodes.orEmpty().isEmpty() -> {
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = colors.card),
                                        border = BorderStroke(0.75.dp, colors.cardBorder)
                                    ) {
                                        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.brand)
                                            Meta("正在获取最新物流轨迹…")
                                        }
                                    }
                                }
                                trace?.nodes.orEmpty().isNotEmpty() -> {
                                    if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodySmall, color = colors.statusAmber)
                                    val accent = colors.statusColor(p).let { if (it == colors.textSecondary) colors.brand else it }
                                    TraceTimeline(trace!!.nodes, accent = accent) {
                                        copy(c, it)
                                        showToast("已复制物流轨迹")
                                    }
                                }
                                error.isNotBlank() -> {
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = colors.card),
                                        border = BorderStroke(0.75.dp, colors.cardBorder)
                                    ) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text("轨迹加载失败", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.statusDanger)
                                            Meta(error)
                                            FilledTonalButton(onClick = { retry++ }, shape = RoundedCornerShape(12.dp)) { Text("重新加载") }
                                        }
                                    }
                                }
                                else -> {
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = colors.card),
                                        border = BorderStroke(0.75.dp, colors.cardBorder)
                                    ) {
                                        Text("暂无轨迹动态，可能尚未揽收或接口未返回", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                    }
                                }
                            }
                        }
                    }

                    // 5. Parcel Info Card
                    if (infoFields.isNotEmpty()) {
                        item(key = "parcel-info") {
                            FieldCard("包裹信息", infoFields) {
                                copy(c, it)
                                showToast("已复制")
                            }
                        }
                    }

                    // 6. Delivery & Contact Card
                    if (deliveryEntries.isNotEmpty()) {
                        item(key = "delivery-contact") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                ParcelSectionHeader(title = "配送与联系")
                                Card(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = colors.card),
                                    border = BorderStroke(0.75.dp, colors.cardBorder)
                                ) {
                                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                                        deliveryEntries.forEachIndexed { index, entry ->
                                            when (entry) {
                                                is DeliveryEntry.TextField -> {
                                                    Row(
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .combinedClickable(
                                                                onClick = { copy(c, entry.value); showToast("已复制${entry.label}") },
                                                                onLongClick = { copy(c, entry.value); showToast("已复制${entry.label}") }
                                                            )
                                                            .padding(vertical = 11.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                    ) {
                                                        Text(entry.label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                                                        Text(entry.value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
                                                    }
                                                }
                                                is DeliveryEntry.ActionField -> {
                                                    Row(
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .combinedClickable(
                                                                onClick = {
                                                                    if (!launchUri(c, entry.uri, entry.isDial)) {
                                                                        copy(c, entry.value)
                                                                        showToast("已复制${entry.label}")
                                                                    }
                                                                },
                                                                onLongClick = {
                                                                    copy(c, entry.value)
                                                                    showToast("已复制${entry.label}")
                                                                }
                                                            )
                                                            .padding(vertical = 11.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                    ) {
                                                        Text(entry.label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                                                        Text(
                                                            entry.value,
                                                            Modifier.weight(1f),
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontFamily = FontFamily.Monospace,
                                                            fontWeight = FontWeight.Medium,
                                                            color = colors.brand,
                                                            textAlign = TextAlign.End
                                                        )
                                                    }
                                                }
                                            }
                                            if (index < deliveryEntries.lastIndex) HorizontalDivider(color = colors.divider)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            toast?.let { msg ->
                CopyToastBanner(
                    message = msg,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp, start = 20.dp, end = 20.dp)
                )
            }
        }
    }
}

@Composable
private fun QuickActionPill(title: String, tint: Color, onClick: () -> Unit) {
    val colors = LocalParcelColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = colors.card,
        border = BorderStroke(0.85.dp, tint.copy(alpha = 0.28f))
    ) {
        Text(
            title,
            Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountScreen(
    accounts: Set<Channel>,
    states: Map<Channel, AccountState>,
    busy: Boolean,
    background: Boolean,
    updated: Long,
    lastSync: Map<Channel, Long>,
    pending: Set<Channel>,
    compact: Boolean,
    groupStations: Boolean,
    onCompact: (Boolean) -> Unit,
    onGroupStations: (Boolean) -> Unit,
    onRefresh: (Channel?, Boolean) -> Unit,
    onBack: () -> Unit,
    onLogin: (Channel) -> Unit,
    onBackground: (Boolean) -> Unit,
    onLogout: (Channel) -> Unit
) {
    val c = LocalContext.current.applicationContext
    val colors = LocalParcelColors.current
    val expiredChannels = ParcelFormatting.channelDisplayOrder.filter { states[it] == AccountState.EXPIRED }
    val canSyncAny = accounts.any { states[it] != AccountState.EXPIRED }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text("账号管理", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }
            )
        }
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Top Sync Overview Card
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.card),
                border = BorderStroke(0.75.dp, colors.cardBorder)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "已连接 ${accounts.size} / ${Channel.entries.size} 个渠道",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Meta("各平台独立管理，按运单号、订单号与取件码自动合并去重。")
                    }
                    LinearProgressIndicator(
                        progress = { accounts.size.toFloat() / Channel.entries.size.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                        color = colors.brand,
                        trackColor = colors.muted
                    )
                    if (expiredChannels.isNotEmpty()) {
                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), color = colors.statusAmberSurface) {
                            Text(
                                "${expiredChannels.joinToString("、") { it.title }}登录已过期，请重新登录恢复同步。",
                                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.statusAmber
                            )
                        }
                    }
                    if (updated > 0L) {
                        Meta("最近同步：" + SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA).format(Date(updated)))
                    }
                    if (canSyncAny) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onRefresh(null, false) },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.brandButton, contentColor = Color.White)
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(if (busy) "同步中…" else "同步全部账号", Modifier.padding(vertical = 4.dp), fontWeight = FontWeight.SemiBold)
                            }
                            FilledTonalButton(
                                onClick = { onRefresh(null, true) },
                                enabled = !busy,
                                shape = RoundedCornerShape(13.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                            ) { Text("180 天", fontWeight = FontWeight.SemiBold, color = colors.brand) }
                        }
                    }
                }
            }

            // 2. Grouped Commerce Channels (5)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ParcelSectionHeader(title = "电商平台", count = ParcelFormatting.commerceChannels.size, accent = colors.brand)
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    border = BorderStroke(0.75.dp, colors.cardBorder)
                ) {
                    Column {
                        ParcelFormatting.commerceChannels.forEachIndexed { idx, ch ->
                            AccountRow(
                                context = c,
                                ch = ch,
                                connected = ch in accounts,
                                state = states[ch] ?: AccountState.NOT_LOGGED_IN,
                                lastSynced = lastSync[ch] ?: 0L,
                                syncing = ch in pending,
                                busy = busy,
                                onLogin = { onLogin(ch) },
                                onRefresh = { onRefresh(ch, false) },
                                onLogout = { onLogout(ch) }
                            )
                            if (idx < ParcelFormatting.commerceChannels.lastIndex) {
                                HorizontalDivider(Modifier.padding(start = 68.dp), color = colors.divider)
                            }
                        }
                    }
                }
            }

            // 3. Grouped Carrier & Locker Channels (4)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ParcelSectionHeader(title = "快递与驿站", count = ParcelFormatting.carrierChannels.size, accent = colors.statusReady)
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    border = BorderStroke(0.75.dp, colors.cardBorder)
                ) {
                    Column {
                        ParcelFormatting.carrierChannels.forEachIndexed { idx, ch ->
                            AccountRow(
                                context = c,
                                ch = ch,
                                connected = ch in accounts,
                                state = states[ch] ?: AccountState.NOT_LOGGED_IN,
                                lastSynced = lastSync[ch] ?: 0L,
                                syncing = ch in pending,
                                busy = busy,
                                onLogin = { onLogin(ch) },
                                onRefresh = { onRefresh(ch, false) },
                                onLogout = { onLogout(ch) }
                            )
                            if (idx < ParcelFormatting.carrierChannels.lastIndex) {
                                HorizontalDivider(Modifier.padding(start = 68.dp), color = colors.divider)
                            }
                        }
                    }
                }
            }

            // 4. Background Notifications Card (Android-specific)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ParcelSectionHeader(title = "后台刷新与到站通知")
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    border = BorderStroke(0.75.dp, colors.cardBorder)
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("后台刷新与到站通知", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                Meta("系统调度约每 30 分钟，不能保证准时。")
                            }
                            Switch(checked = background, onCheckedChange = onBackground, enabled = !busy)
                        }
                        if (background) {
                            HorizontalDivider(color = colors.divider)
                            var preview by remember { mutableStateOf(ParcelNotifications.preview(c)) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("通知显示取件详情", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                    Meta("通知可能展示商品、取件码和驿站，请留意锁屏设置。")
                                }
                                Switch(checked = preview, onCheckedChange = { preview = it; ParcelNotifications.setPreview(c, it) })
                            }
                        }
                    }
                }
            }

            // 5. Preferences Card
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ParcelSectionHeader(title = "浏览偏好")
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    border = BorderStroke(0.75.dp, colors.cardBorder)
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("紧凑显示已签收包裹", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                Meta("折叠已签收详情，列表一屏可浏览更多记录")
                            }
                            Switch(checked = compact, onCheckedChange = onCompact)
                        }
                        HorizontalDivider(color = colors.divider)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("待取件按驿站分组", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                Meta("将同一菜鸟驿站或快递柜的待取包裹归为一组")
                            }
                            Switch(checked = groupStations, onCheckedChange = onGroupStations)
                        }
                    }
                }
            }

            // 6. Privacy Card
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.card),
                border = BorderStroke(0.75.dp, colors.cardBorder)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("本地隐私保护", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Meta("各平台登录信息保存在本机独立存储，中通、圆通、丰巢与拼多多粘贴凭据由 Android Keystore 加密保护，仅向对应官方 HTTPS 域名发送。待验证不代表已登录；同步失败不会自动清除凭据。")
                }
            }
        }
    }
}

@Composable
private fun AccountRow(
    context: Context,
    ch: Channel,
    connected: Boolean,
    state: AccountState,
    lastSynced: Long,
    syncing: Boolean,
    busy: Boolean,
    onLogin: () -> Unit,
    onRefresh: () -> Unit,
    onLogout: () -> Unit
) {
    val colors = LocalParcelColors.current
    var menuOpen by remember { mutableStateOf(false) }
    val channelColor = colors.channelColor(ch)
    val name = if (ch == Channel.JD) "京东" else ch.title
    val subtitle = when (ch) {
        Channel.TAOBAO -> "收件 · 亲友件 · 取件码"
        Channel.JD -> "京东快递 · 订单 · 取件码"
        Channel.PDD -> "订单 · 多多驿站取件码"
        Channel.MI -> "官方商城订单 · 补全商品名图"
        Channel.HW -> "官方商城订单 · 补全商品名图"
        Channel.SF -> "近 60 件我收运单 · 实时轨迹"
        Channel.FC -> "快递柜待取件 · 取件码与格口"
        Channel.ZTO -> "收件 · 寄件 · 亲友件"
        Channel.YTO -> "收件 · 寄件"
    }
    val phone = remember(connected, ch) {
        if (connected && ch in setOf(Channel.ZTO, Channel.YTO, Channel.FC)) {
            CarrierCredentials.load(context, ch)?.phone.orEmpty()
        } else ""
    }
    val statusColor = when {
        syncing -> colors.brand
        state == AccountState.VERIFIED -> colors.statusReady
        state == AccountState.EXPIRED || state == AccountState.PARTIAL -> colors.statusAmber
        state == AccountState.FAILED -> colors.statusDanger
        state == AccountState.SAVED -> colors.brand
        else -> colors.textSecondary
    }
    val needsJdOrders = connected && ch == Channel.JD && state != AccountState.EXPIRED &&
        !WebAccounts.hasOrders(context, WebAccounts.id(context, ch))

    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PlatformMark(ch.label.take(1), channelColor)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (connected || state != AccountState.NOT_LOGGED_IN) {
                        InlineToneTag(if (syncing) "同步中" else state.label, statusColor)
                    }
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (connected) {
                    val details = buildList {
                        if (phone.length == 11) add(phone.take(3) + "****" + phone.takeLast(4))
                        if (lastSynced > 0L) add("同步 " + SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(lastSynced)))
                    }
                    if (details.isNotEmpty()) {
                        Text(details.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                }
            }

            if (!connected) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.brandSoft,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy, role = Role.Button, onClick = onLogin)
                ) {
                    Text("登录", Modifier.padding(horizontal = 14.dp, vertical = 9.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.brand)
                }
            } else if (state == AccountState.EXPIRED) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.statusAmber.copy(alpha = 0.14f),
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy, role = Role.Button, onClick = onLogin)
                    ) {
                        Text("重登", Modifier.padding(horizontal = 12.dp, vertical = 9.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.statusAmber)
                    }
                    Box {
                        TextButton(onClick = { menuOpen = true }, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("⋯", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("重新登录") }, onClick = { menuOpen = false; onLogin() })
                            DropdownMenuItem(text = { Text("退出登录", color = colors.statusDanger) }, onClick = { menuOpen = false; onLogout() })
                        }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = onRefresh, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("↻", style = MaterialTheme.typography.titleMedium, color = if (busy) colors.textSecondary else colors.brand)
                    }
                    Box {
                        TextButton(onClick = { menuOpen = true }, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("⋯", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("立即同步") }, enabled = !busy, onClick = { menuOpen = false; onRefresh() })
                            if (needsJdOrders) {
                                DropdownMenuItem(
                                    text = { Text("开启京东商城订单同步（最多 30 单）") },
                                    enabled = !busy,
                                    onClick = {
                                        menuOpen = false
                                        WebAccounts.enableOrders(context)
                                        onRefresh()
                                    }
                                )
                            }
                            DropdownMenuItem(text = { Text("重新登录") }, onClick = { menuOpen = false; onLogin() })
                            DropdownMenuItem(text = { Text("退出登录", color = colors.statusDanger) }, onClick = { menuOpen = false; onLogout() })
                        }
                    }
                }
            }
        }

        if (state == AccountState.EXPIRED) {
            Text(
                "登录已失效，同步已暂停。重新登录即可恢复。",
                Modifier.padding(start = 54.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.statusAmber
            )
        }
        if (needsJdOrders) {
            Text(
                "开启京东商城订单同步（最多 30 单）",
                Modifier
                    .padding(start = 54.dp)
                    .clickable(enabled = !busy) {
                        WebAccounts.enableOrders(context)
                        onRefresh()
                    },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = colors.brand
            )
        }
    }
}

@Composable
internal fun PlatformMark(mark: String, color: Color) {
    Box(Modifier.size(42.dp).background(color.copy(alpha = 0.13f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Text(mark, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
    }
}
