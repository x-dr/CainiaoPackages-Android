package io.github.xdr.cainiaopackages

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class ParcelPalette(
    val canvas: Color,
    val card: Color,
    val elevatedSurface: Color,
    val muted: Color,
    val subtleInset: Color,
    val cardBorder: Color,
    val divider: Color,
    val brand: Color,
    val brandButton: Color,
    val brandSoft: Color,
    val brandBorder: Color,
    val statusReady: Color,
    val statusReadySurface: Color,
    val statusReadyBorder: Color,
    val statusAmber: Color,
    val statusAmberSurface: Color,
    val statusAmberBorder: Color,
    val statusFriend: Color,
    val statusDanger: Color,
    val statusDangerSurface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val channelTaobao: Color,
    val channelJd: Color,
    val channelPdd: Color,
    val channelSf: Color,
    val channelFc: Color,
    val channelZto: Color,
    val channelYto: Color,
    val channelMi: Color,
    val channelHw: Color
) {
    val statusTransit: Color get() = brand

    fun channelColor(ch: Channel): Color = when (ch) {
        Channel.TAOBAO -> channelTaobao
        Channel.JD -> channelJd
        Channel.PDD -> channelPdd
        Channel.SF -> channelSf
        Channel.FC -> channelFc
        Channel.ZTO -> channelZto
        Channel.YTO -> channelYto
        Channel.MI -> channelMi
        Channel.HW -> channelHw
    }

    fun statusColor(p: Parcel): Color = when {
        p.signed -> textSecondary
        p.arrived -> statusReady
        else -> statusTransit
    }
}

private val LightParcelPalette = ParcelPalette(
    canvas = Color(0xFFF3F6F8),
    card = Color(0xFFFFFFFF),
    elevatedSurface = Color(0xFFFFFFFF),
    muted = Color(0xFFEBF0F4),
    subtleInset = Color(0xFFF6F8FA),
    cardBorder = Color(0xFF0F172A).copy(alpha = 0.07f),
    divider = Color(0xFF0F172A).copy(alpha = 0.08f),
    brand = Color(0xFF0A7B77),
    brandButton = Color(0xFF0A7B77),
    brandSoft = Color(0xFF0A7B77).copy(alpha = 0.11f),
    brandBorder = Color(0xFF0A7B77).copy(alpha = 0.28f),
    statusReady = Color(0xFF0B7A4B),
    statusReadySurface = Color(0xFFECFDF5),
    statusReadyBorder = Color(0xFF0B7A4B).copy(alpha = 0.24f),
    statusAmber = Color(0xFFC2570A),
    statusAmberSurface = Color(0xFFFFF7ED),
    statusAmberBorder = Color(0xFFC2570A).copy(alpha = 0.24f),
    statusFriend = Color(0xFF6D42C7),
    statusDanger = Color(0xFFC81E1E),
    statusDangerSurface = Color(0xFFFEF2F2),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF5A6577),
    channelTaobao = Color(0xFFD95B00),
    channelJd = Color(0xFFC81E1E),
    channelPdd = Color(0xFFC71D4E),
    channelSf = Color(0xFF1F2937),
    channelFc = Color(0xFF0B7A4B),
    channelZto = Color(0xFF1D63D8),
    channelYto = Color(0xFF6D42C7),
    channelMi = Color(0xFFCC5200),
    channelHw = Color(0xFFB91C1C)
)

private val DarkParcelPalette = ParcelPalette(
    canvas = Color(0xFF0B0F13),
    card = Color(0xFF151B22),
    elevatedSurface = Color(0xFF1B232C),
    muted = Color(0xFF1F2730),
    subtleInset = Color(0xFF10151B),
    cardBorder = Color(0xFFFFFFFF).copy(alpha = 0.09f),
    divider = Color(0xFFFFFFFF).copy(alpha = 0.09f),
    brand = Color(0xFF2DC4BD),
    brandButton = Color(0xFF0D807B),
    brandSoft = Color(0xFF2DC4BD).copy(alpha = 0.16f),
    brandBorder = Color(0xFF2DC4BD).copy(alpha = 0.35f),
    statusReady = Color(0xFF34D399),
    statusReadySurface = Color(0xFF0E2920),
    statusReadyBorder = Color(0xFF34D399).copy(alpha = 0.28f),
    statusAmber = Color(0xFFFB923C),
    statusAmberSurface = Color(0xFF2B1B0F),
    statusAmberBorder = Color(0xFFFB923C).copy(alpha = 0.28f),
    statusFriend = Color(0xFFA78BFA),
    statusDanger = Color(0xFFF87171),
    statusDangerSurface = Color(0xFF2C1417),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFF94A3B8),
    channelTaobao = Color(0xFFFB923C),
    channelJd = Color(0xFFF87171),
    channelPdd = Color(0xFFFB7185),
    channelSf = Color(0xFFE2E8F0),
    channelFc = Color(0xFF34D399),
    channelZto = Color(0xFF60A5FA),
    channelYto = Color(0xFFA78BFA),
    channelMi = Color(0xFFFB923C),
    channelHw = Color(0xFFF87171)
)

internal val LocalParcelColors = staticCompositionLocalOf { LightParcelPalette }

@Composable
internal fun ParcelTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) DarkParcelPalette else LightParcelPalette
    val colorScheme = if (dark) {
        darkColorScheme(
            primary = palette.brand,
            onPrimary = Color(0xFF003734),
            secondary = palette.statusReady,
            primaryContainer = palette.statusReadySurface,
            onPrimaryContainer = Color(0xFF75E6B4),
            tertiary = palette.statusFriend,
            background = palette.canvas,
            surface = palette.card,
            surfaceVariant = palette.muted,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outlineVariant = palette.divider,
            error = palette.statusDanger,
            errorContainer = palette.statusDangerSurface,
            onErrorContainer = palette.statusDanger
        )
    } else {
        lightColorScheme(
            primary = palette.brand,
            onPrimary = Color.White,
            secondary = palette.statusReady,
            primaryContainer = palette.statusReadySurface,
            onPrimaryContainer = Color(0xFF075738),
            tertiary = palette.statusFriend,
            background = palette.canvas,
            surface = palette.card,
            surfaceVariant = palette.muted,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outlineVariant = palette.divider,
            error = palette.statusDanger,
            errorContainer = palette.statusDangerSurface,
            onErrorContainer = palette.statusDanger
        )
    }
    CompositionLocalProvider(LocalParcelColors provides palette) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}

object ParcelFormatting {
    val channelDisplayOrder: List<Channel> = listOf(
        Channel.TAOBAO, Channel.JD, Channel.PDD, Channel.SF, Channel.FC,
        Channel.ZTO, Channel.YTO, Channel.MI, Channel.HW
    )

    val commerceChannels: List<Channel> = listOf(
        Channel.TAOBAO, Channel.JD, Channel.PDD, Channel.MI, Channel.HW
    )

    val carrierChannels: List<Channel> = listOf(
        Channel.SF, Channel.FC, Channel.ZTO, Channel.YTO
    )

    /** Compact display timestamp stripping year and seconds (`yyyy-MM-dd HH:mm...` -> `MM-dd HH:mm`). */
    fun shortTimestamp(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val prefix16 = trimmed.take(16)
        if (prefix16.length >= 16 && prefix16[4] == '-') {
            return prefix16.drop(5)
        }
        return prefix16
    }

    /** Relative Chinese timestamp for manual parcels and recent sync display. */
    fun relativeTime(epochMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (epochMillis <= 0L) return ""
        val diff = nowMillis - epochMillis
        if (diff < 60_000L) return "刚刚"
        val minutes = diff / 60_000L
        if (minutes < 60L) return "${minutes} 分钟前"
        val hours = minutes / 60L
        if (hours < 24L) return "${hours} 小时前"
        val days = hours / 24L
        if (days < 30L) return "${days} 天前"
        return SimpleDateFormat("MM-dd", Locale.CHINA).format(Date(epochMillis))
    }

    fun statusTitle(p: Parcel): String = when {
        p.signed -> "已签收"
        p.arrived -> "待取件"
        else -> p.status.ifBlank { p.label.ifBlank { "运输中" } }
    }

    /** 4-stage delivery progress (0 = 待发货/揽收, 1 = 运输中, 2 = 派送中/待取件, 3 = 已签收). */
    fun progressStage(p: Parcel): Int {
        if (p.signed) return 3
        val code = p.statusCode.uppercase(Locale.ROOT)
        if (p.arrived || code == "DELIVERING" || p.status.contains("派送") || p.status.contains("派件")) return 2
        if (code in setOf("WAIT_SEND", "WAIT_CONSIGN", "WAIT_DELIVERY", "CREATED") ||
            p.status in setOf("待发货", "待揽收", "等待发货", "等待揽收")
        ) return 0
        return 1
    }

    fun telUri(raw: String): String? {
        val cleaned = raw.filter { it in "0123456789+*#-" }
        return if (cleaned.length >= 5) "tel:$cleaned" else null
    }

    fun geoUri(raw: String): String? {
        val parts = raw.trim().split(',')
        if (parts.size != 2) return null
        val lat = parts[0].trim().toDoubleOrNull() ?: return null
        val lng = parts[1].trim().toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 || (lat == 0.0 && lng == 0.0)) return null
        val coord = String.format(Locale.US, "%.6f,%.6f", lat, lng)
        return "geo:$coord?q=$coord"
    }

    fun routeEndpoints(route: String): Pair<String, String>? {
        val parts = route.split("→").map { it.trim() }
        if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) return null
        return parts[0] to parts[1]
    }
}

@Composable
internal fun ParcelBadge(title: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f)) {
        Text(
            title,
            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun ParcelSectionHeader(
    title: String,
    count: Int? = null,
    accent: Color = LocalParcelColors.current.textSecondary,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalParcelColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(7.dp).background(accent, CircleShape))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
        if (count != null) {
            Surface(shape = RoundedCornerShape(50), color = colors.muted) {
                Text(
                    count.toString(),
                    Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary
                )
            }
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
internal fun ParcelEmptyCard(
    badgeText: String,
    title: String,
    message: String,
    tint: Color = LocalParcelColors.current.brand,
    actionTitle: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = LocalParcelColors.current
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        border = BorderStroke(0.75.dp, colors.cardBorder)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier.size(56.dp).background(tint.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(badgeText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tint)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Text(message, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, textAlign = TextAlign.Center)
            }
            if (actionTitle != null && onAction != null) {
                Button(
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.brandButton, contentColor = Color.White)
                ) {
                    Text(actionTitle, Modifier.padding(vertical = 4.dp), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun CopyToastBanner(message: String, modifier: Modifier = Modifier) {
    val colors = LocalParcelColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = colors.elevatedSurface,
        shadowElevation = 8.dp,
        border = BorderStroke(0.75.dp, colors.cardBorder)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("✓", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colors.statusReady)
            Text(message, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun InlineCopyButton(
    value: String,
    label: String = "复制",
    copiedLabel: String = "已复制",
    tint: Color = LocalParcelColors.current.brand,
    onCopied: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = LocalParcelColors.current
    val scope = rememberCoroutineScope()
    var copied by remember(value) { mutableStateOf(false) }
    var resetJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { resetJob?.cancel() } }
    val activeColor = if (copied) colors.statusReady else tint
    Surface(
        shape = RoundedCornerShape(50),
        color = activeColor.copy(alpha = 0.13f),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClickLabel = if (copied) copiedLabel else label) {
                if (value.isBlank()) return@clickable
                copy(context, value)
                onCopied?.invoke()
                copied = true
                resetJob?.cancel()
                resetJob = scope.launch {
                    delay(1500)
                    copied = false
                }
            }
    ) {
        Text(
            if (copied) "✓ $copiedLabel" else label,
            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = activeColor
        )
    }
}
