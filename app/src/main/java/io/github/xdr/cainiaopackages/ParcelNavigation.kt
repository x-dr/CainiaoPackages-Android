package io.github.xdr.cainiaopackages

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val validTrackingRegex = Regex("[A-Z0-9-]{4,64}")

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ParcelTabs(
    view: ParcelList,
    tab: Tab,
    channel: Channel?,
    counts: Map<Channel?, Int>,
    accounts: Set<Channel>,
    states: Map<Channel, AccountState>,
    onTab: (Tab) -> Unit,
    onChannel: (Channel?) -> Unit,
    onLogin: (Channel) -> Unit
) {
    val colors = LocalParcelColors.current
    val categories = rememberScrollState()
    LaunchedEffect(tab) { if (tab == Tab.ALL || tab == Tab.ACTIVE) categories.animateScrollTo(0) }

    Column(Modifier.fillMaxWidth().background(colors.canvas)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(categories).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Tab.entries.forEach { item ->
                val active = item == tab
                val count = view.count(item)
                Column(
                    Modifier
                        .semantics { selected = active }
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Tab) { onTab(item) }
                        .padding(horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        Modifier.padding(top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            item.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) colors.textPrimary else colors.textSecondary,
                            maxLines = 1
                        )
                        if (count > 0 || active) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (active) colors.brandSoft else colors.muted
                            ) {
                                Text(
                                    count.toString(),
                                    Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) colors.brand else colors.textSecondary
                                )
                            }
                        }
                    }
                    Box(
                        Modifier
                            .width(28.dp)
                            .height(2.5.dp)
                            .background(if (active) colors.brand else Color.Transparent, RoundedCornerShape(50))
                    )
                }
            }
        }

        if (tab != Tab.MANUAL) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                for (ch in listOf(null) + ParcelFormatting.channelDisplayOrder) {
                    val active = ch == channel
                    val expired = ch != null && states[ch] == AccountState.EXPIRED
                    val count = counts[ch] ?: 0
                    val label = ch?.label ?: "全部渠道"
                    val connected = ch != null && ch in accounts
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (active) colors.brandButton else colors.card,
                        border = if (active) null else BorderStroke(0.75.dp, if (expired) colors.statusAmberBorder else colors.cardBorder),
                        modifier = Modifier.semantics { selected = active }
                    ) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .combinedClickable(
                                    onClick = { onChannel(ch) },
                                    onLongClickLabel = ch?.let { (if (connected) "重新登录" else "登录") + it.title },
                                    onLongClick = ch?.let { target -> { onLogin(target) } }
                                )
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (ch != null) {
                                if (expired) {
                                    Text(
                                        "!",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (active) Color.White else colors.statusAmber
                                    )
                                } else {
                                    Box(
                                        Modifier
                                            .size(6.dp)
                                            .background(
                                                if (active) Color.White.copy(alpha = 0.9f) else colors.channelColor(ch),
                                                CircleShape
                                            )
                                    )
                                }
                            }
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = when {
                                    active -> Color.White
                                    count > 0 || ch == null || expired -> colors.textPrimary
                                    else -> colors.textSecondary
                                },
                                maxLines = 1
                            )
                            if (ch != null && count > 0) {
                                Text(
                                    count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) Color.White.copy(alpha = 0.9f) else colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = colors.divider)
    }
}

@Composable
internal fun SyncStatusBar(
    busy: Boolean,
    pending: Set<Channel>,
    updated: Long,
    expiredCount: Int,
    onOpenAccounts: () -> Unit,
    onRefresh: () -> Unit
) {
    val colors = LocalParcelColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.brand)
            Text(
                if (pending.isEmpty()) "正在同步快递…" else "正在同步 " + pending.joinToString("、") { it.label },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
        } else if (updated > 0L) {
            val formatted = remember(updated) {
                SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA).format(Date(updated))
            }
            Text(
                "更新于 $formatted",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1
            )
        } else {
            Text(
                "下拉或点右侧刷新",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1
            )
        }

        Spacer(Modifier.weight(1f))

        if (expiredCount > 0) {
            Surface(
                shape = RoundedCornerShape(50),
                color = colors.statusAmberSurface,
                border = BorderStroke(0.75.dp, colors.statusAmberBorder),
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onOpenAccounts)
            ) {
                Text(
                    "$expiredCount 个过期",
                    Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.statusAmber
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(50),
            color = colors.brandSoft,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable(enabled = !busy, role = Role.Button, onClickLabel = "刷新全部包裹", onClick = onRefresh)
        ) {
            Text(
                "↻ 刷新",
                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (busy) colors.textSecondary else colors.brand
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QueryScreen(
    initial: ManualParcel?,
    recent: List<String>,
    onBack: () -> Unit,
    onQuery: suspend (String) -> Trace,
    onClear: () -> Unit,
    onRemove: (String) -> Unit
) {
    val c = LocalContext.current
    val colors = LocalParcelColors.current
    val scope = rememberCoroutineScope()
    var no by remember(initial?.mailNo) { mutableStateOf(initial?.mailNo.orEmpty()) }
    var queried by remember(initial?.mailNo) { mutableStateOf(initial?.mailNo.orEmpty()) }
    var trace by remember(initial?.mailNo) { mutableStateOf(initial?.trace) }
    var error by remember(initial?.mailNo) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var saved by remember(initial?.mailNo) { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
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

    val normalized = AccountPolicy.normalized(no)
    val validInput = normalized.matches(validTrackingRegex)

    fun run(target: String = no) {
        val value = AccountPolicy.normalized(target)
        if (busy) return
        if (!value.matches(validTrackingRegex)) {
            error = "请输入 4–64 位字母、数字或连字符。"
            return
        }
        no = value
        queried = value
        busy = true
        error = ""
        saved = false
        scope.launch {
            try {
                val res = onQuery(value)
                trace = res
                saved = res.nodes.isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = message(e)
            } finally {
                busy = false
            }
        }
    }

    // Auto-refresh live trace when opened from a saved manual parcel.
    LaunchedEffect(initial?.mailNo) {
        val number = initial?.mailNo.orEmpty()
        if (number.isNotBlank()) run(number)
    }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text("快递查询", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "search-card") {
                    Card(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.card),
                        border = BorderStroke(0.75.dp, colors.cardBorder)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("输入快递单号", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Meta("自动匹配京东、顺丰、菜鸟、圆通、中通多渠道物流轨迹")
                            }
                            OutlinedTextField(
                                value = no,
                                onValueChange = { no = it; error = "" },
                                singleLine = true,
                                enabled = !busy,
                                placeholder = { Text("粘贴或输入运单号") },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Characters,
                                    imeAction = ImeAction.Search
                                ),
                                keyboardActions = KeyboardActions(onSearch = { run() }),
                                modifier = Modifier.fillMaxWidth(),
                                trailingIcon = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (no.isNotEmpty()) {
                                            TextButton(
                                                enabled = !busy,
                                                onClick = { no = ""; error = "" },
                                                contentPadding = PaddingValues(horizontal = 6.dp)
                                            ) { Text("×", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary) }
                                        }
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                val clipboard = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.let {
                                                    no = AccountPolicy.normalized(it.toString())
                                                    error = ""
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) { Text("粘贴", fontWeight = FontWeight.SemiBold, color = colors.brand) }
                                    }
                                }
                            )
                            if (no.isNotBlank() && !validInput) {
                                Text(
                                    "请输入 4–64 位字母、数字或连字符。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.statusAmber
                                )
                            }
                            Button(
                                onClick = { run() },
                                enabled = !busy && validInput,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.brandButton, contentColor = Color.White)
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(if (busy) "正在查询…" else "查询物流", Modifier.padding(vertical = 4.dp), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                if (queried.isNotBlank()) {
                    item(key = "result-summary") {
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            border = BorderStroke(0.75.dp, colors.cardBorder)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        trace?.company?.ifBlank { "物流查询结果" } ?: "物流查询结果",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val st = trace?.status.orEmpty()
                                    if (st.isNotBlank()) ParcelBadge(st, colors.brand)
                                }
                                Surface(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(11.dp),
                                    color = colors.subtleInset
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            queried,
                                            Modifier.weight(1f),
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        InlineCopyButton(value = queried, onCopied = { showToast("已复制运单号") })
                                    }
                                }
                                if (saved) {
                                    Text(
                                        "✓ 已自动保存到首页「手动」分类",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.statusReady
                                    )
                                }
                            }
                        }
                    }

                    trace?.detail?.let { detail ->
                        val fields = detail.fields()
                        if (fields.isNotEmpty()) {
                            item(key = "sf-detail") {
                                FieldCard("运单详情", fields) {
                                    copy(c, it)
                                    showToast("已复制")
                                }
                            }
                        }
                    }

                    item(key = "trace-section") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ParcelSectionHeader(
                                title = "物流轨迹",
                                count = trace?.nodes?.takeIf { it.isNotEmpty() }?.size,
                                accent = colors.brand
                            )
                            when {
                                busy && trace?.nodes.orEmpty().isEmpty() -> {
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = colors.card),
                                        border = BorderStroke(0.75.dp, colors.cardBorder)
                                    ) {
                                        Row(
                                            Modifier.padding(16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.brand)
                                            Meta("正在获取物流轨迹…")
                                        }
                                    }
                                }
                                error.isNotBlank() && trace?.nodes.orEmpty().isEmpty() -> {
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = colors.card),
                                        border = BorderStroke(0.75.dp, colors.statusAmberBorder)
                                    ) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text("查询失败", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.statusAmber)
                                            Meta(error)
                                            FilledTonalButton(onClick = { run(queried) }, enabled = !busy, shape = RoundedCornerShape(12.dp)) {
                                                Text("重新查询")
                                            }
                                        }
                                    }
                                }
                                trace?.nodes.orEmpty().isNotEmpty() -> {
                                    if (error.isNotBlank()) {
                                        Text(error, style = MaterialTheme.typography.bodySmall, color = colors.statusAmber)
                                    }
                                    TraceTimeline(trace!!.nodes) {
                                        copy(c, it)
                                        showToast("已复制物流轨迹")
                                    }
                                }
                                else -> {
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = colors.card),
                                        border = BorderStroke(0.75.dp, colors.cardBorder)
                                    ) {
                                        Text(
                                            "暂无轨迹，可能尚未揽收或单号有误",
                                            Modifier.padding(16.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (recent.isNotEmpty()) {
                    item(key = "recent-card") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ParcelSectionHeader(title = "最近查询", count = recent.size) {
                                TextButton(onClick = { confirmClear = true }, enabled = !busy) { Text("清空") }
                            }
                            Card(
                                Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = colors.card),
                                border = BorderStroke(0.75.dp, colors.cardBorder)
                            ) {
                                Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                    recent.forEachIndexed { index, number ->
                                        Row(
                                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                number,
                                                Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable(enabled = !busy) { run(number) }
                                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            TextButton(onClick = { copy(c, number); showToast("已复制运单号") }) { Text("复制") }
                                            TextButton(enabled = !busy, onClick = { onRemove(number) }) {
                                                Text("×", color = colors.textSecondary)
                                            }
                                        }
                                        if (index < recent.lastIndex) HorizontalDivider(color = colors.divider)
                                    }
                                }
                            }
                        }
                    }
                } else if (queried.isBlank()) {
                    item(key = "query-hint") {
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            border = BorderStroke(0.75.dp, colors.cardBorder)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Meta("查询成功的运单会自动保存到首页「手动」分类，退出账号后仍保留，随时下拉更新。")
                                Meta("未连接菜鸟或没有轨迹时，可通过中通、圆通公开查件。京东和顺丰运单优先使用对应账号。")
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

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空最近查询记录？") },
            text = { Text("已保存的手动包裹不受影响。") },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClear() }) {
                    Text("清空记录", color = colors.statusDanger)
                }
            }
        )
    }
}

@Composable
internal fun OfficialPickupApps() {
    val context = LocalContext.current
    val colors = LocalParcelColors.current
    var notice by remember { mutableStateOf("") }
    fun launch(app: String, name: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(app)
        notice = if (intent != null && runCatching { context.startActivity(intent) }.isSuccess) ""
        else "无法打开" + name + "，请确认已安装官方 App。"
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        border = BorderStroke(0.75.dp, colors.cardBorder)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("取件身份码", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Meta("请打开对应 App 后，在官方取件页面出示身份码。此处仅打开 App 首页。")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { launch("com.cainiao.wireless", "菜鸟") }, shape = RoundedCornerShape(12.dp)) { Text("打开菜鸟") }
                OutlinedButton(onClick = { launch("com.jingdong.app.mall", "京东") }, shape = RoundedCornerShape(12.dp)) { Text("打开京东") }
            }
            if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall, color = colors.statusDanger)
        }
    }
}

@Composable
internal fun ParcelOverview(view: ParcelList, activeTab: Tab, select: (Tab) -> Unit) {
    val colors = LocalParcelColors.current
    val tiles = listOf(
        Triple(Tab.READY, "待取件", colors.statusReady),
        Triple(Tab.TRANSIT, if (view.deliveringCount == 0) "运输中" else "派送/运输", colors.statusTransit),
        Triple(Tab.SIGNED, "已签收", colors.textSecondary)
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((item, label, tint) in tiles) {
            val count = view.count(item)
            val isActive = activeTab == item
            val borderColor = if (isActive) {
                if (tint == colors.textSecondary) colors.brandBorder else tint.copy(alpha = 0.45f)
            } else colors.cardBorder
            Surface(
                onClick = { select(if (isActive) Tab.ACTIVE else item) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = colors.card,
                border = BorderStroke(if (isActive) 1.dp else 0.75.dp, borderColor)
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(7.dp).background(if (count > 0 || isActive) tint else colors.textSecondary.copy(alpha = 0.4f), CircleShape))
                        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, maxLines = 1)
                    }
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (count > 0) (if (tint == colors.textSecondary) colors.textPrimary else tint) else colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
internal fun DeliveryProgress(p: Parcel) {
    val colors = LocalParcelColors.current
    val stage = ParcelFormatting.progressStage(p)
    val activeColor = colors.statusColor(p).let { if (it == colors.textSecondary) colors.brand else it }
    val labels = listOf(
        if (stage == 0 && p.status.contains("发货")) "待发货" else "已揽收",
        "运输中",
        if (p.arrived && !p.signed) "待取件" else "待取/派送",
        "已签收"
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            labels.indices.forEach { idx ->
                val reached = idx <= stage
                val isCurrent = idx == stage
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    if (isCurrent) {
                        Box(Modifier.size(20.dp).background(activeColor.copy(alpha = 0.18f), CircleShape))
                    }
                    Box(
                        Modifier
                            .size(if (isCurrent) 10.dp else 8.dp)
                            .background(if (reached) activeColor else colors.muted, CircleShape)
                    )
                }
                if (idx < labels.lastIndex) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(2.5.dp)
                            .background(if (idx < stage) activeColor else colors.muted)
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEachIndexed { idx, label ->
                val isCurrent = idx == stage
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        isCurrent -> activeColor
                        idx < stage -> colors.textPrimary
                        else -> colors.textSecondary
                    }
                )
            }
        }
    }
}
