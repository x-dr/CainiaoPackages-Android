package io.github.xdr.cainiaopackages

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ParcelTabs(view: ParcelList, tab: Tab, channel: Channel?, counts: Map<Channel?,Int>,
                        accounts: Set<Channel>, states: Map<Channel,AccountState>,
                        onTab: (Tab)->Unit, onChannel: (Channel?)->Unit, onLogin: (Channel)->Unit) {
    val categories = rememberScrollState()
    LaunchedEffect(tab) { if (tab==Tab.ALL || tab==Tab.ACTIVE) categories.animateScrollTo(0) }
    Row(Modifier.fillMaxWidth().horizontalScroll(categories).padding(horizontal=12.dp),
        horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        Tab.entries.forEach { item ->
            val active = item == tab
            TextButton(onClick={onTab(item)},modifier=Modifier.semantics { selected=active },
                colors=ButtonDefaults.textButtonColors(contentColor=if(active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
                contentPadding=PaddingValues(horizontal=8.dp)) {
                Text(item.label+" "+view.count(item),fontWeight=if(active) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
    if (tab==Tab.MANUAL || accounts.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=3.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        for (ch in listOf(null)+accounts) {
            val active = ch==channel
            val expired = ch!=null && states[ch]==AccountState.EXPIRED
            val label = ch?.label ?: "全部渠道"
            Surface(shape=RoundedCornerShape(50),color=if(active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                modifier=Modifier.semantics { selected=active }) {
                Row(Modifier.combinedClickable(onClick={onChannel(ch)},
                    onLongClickLabel=if(expired) "重新登录"+label else null,
                    onLongClick=if(expired) ({onLogin(ch)}) else null)
                    .padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(label+" "+(counts[ch] ?: 0)+if(expired) " · 已过期" else "",
                        style=MaterialTheme.typography.labelLarge,
                        color=when {active->MaterialTheme.colorScheme.onPrimary;expired->MaterialTheme.colorScheme.error
                            else->MaterialTheme.colorScheme.onSurfaceVariant})
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun QueryScreen(initial: ManualParcel?, recent: List<String>, onBack:()->Unit,
                                     onQuery:suspend(String)->Trace,onClear:()->Unit,onRemove:(String)->Unit) {
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var no by remember { mutableStateOf(initial?.mailNo.orEmpty()) }
    var trace by remember { mutableStateOf(initial?.trace) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun change(value:String) { no=value;trace=null;error="" }
    fun run() {
        val value=AccountPolicy.normalized(no)
        if (busy) return
        if (!value.matches(Regex("[A-Z0-9-]{4,64}"))) { error="请输入有效运单号";return }
        busy=true;error=""
        scope.launch {
            try { trace=onQuery(value) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { error=message(e) }
            finally { busy=false }
        }
    }
    Scaffold(topBar={TopAppBar(title={Text("快递查询")},navigationIcon={TextButton(onClick=onBack){Text("返回")}})}) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(),contentPadding=PaddingValues(16.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {
                OutlinedTextField(no,::change,singleLine=true,enabled=!busy,label={Text("运单号")},
                    modifier=Modifier.fillMaxWidth(),trailingIcon={
                        TextButton(enabled=!busy,onClick={
                            val clipboard=c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.primaryClip?.takeIf { it.itemCount>0 }?.getItemAt(0)?.text?.let { change(it.toString().trim()) }
                        }) { Text("粘贴") }
                    })
                Button(onClick=::run,enabled=!busy,modifier=Modifier.fillMaxWidth()) {
                    Text(if(busy) "查询中…" else if(trace==null) "查询" else "刷新轨迹")
                }
                Meta("手动输入的单号和最近查询保存在本机，退出账号后仍保留。清空最近查询不会删除「手动」运单。")
                Meta("未连接菜鸟或没有轨迹时，可通过中通、圆通公开查件。京东和顺丰运单优先使用对应账号。")
            }
            if (error.isNotBlank()) item { Text(error,color=MaterialTheme.colorScheme.error) }
            trace?.let { value ->
                item {
                    Text(value.company+" "+value.status,style=MaterialTheme.typography.titleMedium)
                    if(value.nodes.isEmpty()) Meta("暂无轨迹")
                }
                value.detail?.let { detail -> item { FieldCard("顺丰运单详情",detail.fields()){copy(c,it)} } }
                if (value.nodes.isNotEmpty()) item { TraceTimeline(value.nodes){copy(c,it)} }
            }
            if(recent.isNotEmpty()) item {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("最近查询",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                    TextButton(onClick=onClear,enabled=!busy){Text("清空")}
                }
            }
            items(recent,key={it}) { number ->
                Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(enabled=!busy,onClick={change(number);run()},modifier=Modifier.weight(1f)){Text(number)}
                    TextButton(onClick={copy(c,number)}){Text("复制")}
                    TextButton(enabled=!busy,onClick={onRemove(number)}){Text("删除")}
                }
            }
        }
    }
}

@Composable internal fun OfficialPickupApps() {
    val context = LocalContext.current
    var notice by remember { mutableStateOf("") }
    fun launch(app:String, name:String) {
        val intent = context.packageManager.getLaunchIntentForPackage(app)
        notice = if (intent!=null && runCatching { context.startActivity(intent) }.isSuccess) ""
            else "无法打开"+name+"，请确认已安装官方 App。"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("取件身份码",style=MaterialTheme.typography.titleSmall)
            Meta("请打开对应 App 后，在官方取件页面出示身份码。此处仅打开 App 首页。")
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick={launch("com.cainiao.wireless","菜鸟")}) { Text("打开菜鸟") }
                OutlinedButton(onClick={launch("com.jingdong.app.mall","京东")}) { Text("打开京东") }
            }
            if (notice.isNotBlank()) Text(notice,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
        }
    }
}

@Composable internal fun ParcelOverview(view: ParcelList, select:(Tab)->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        for ((item,label) in listOf(Tab.READY to "待取件",Tab.TRANSIT to "派送 / 运输",Tab.SIGNED to "已签收")) {
            val color = when(item) {
                Tab.READY -> MaterialTheme.colorScheme.secondary
                Tab.SIGNED -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.primary
            }
            Surface(onClick={select(item)},modifier=Modifier.weight(1f),
                shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(horizontal=12.dp,vertical=10.dp)) {
                    Text(label,style=MaterialTheme.typography.labelMedium,color=color)
                    Text(view.count(item).toString(),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,color=color)
                }
            }
        }
    }
}

@Composable internal fun DeliveryProgress(p: Parcel) {
    val stage=when {
        p.signed -> 3
        p.delivering || p.arrived -> 2
        "待发货" in FilterGroup.LOGISTICS.values(p) -> 0
        else -> 1
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf("待发货","运输中",if(p.arrived) "待取件" else "派送中","已签收").forEachIndexed { index,label ->
            val color=if(index<=stage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                HorizontalDivider(thickness=4.dp,color=color)
                Text(label,style=MaterialTheme.typography.labelMedium,
                    color=if(index==stage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
