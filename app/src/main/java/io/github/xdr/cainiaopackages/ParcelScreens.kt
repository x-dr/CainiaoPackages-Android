package io.github.xdr.cainiaopackages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import java.util.Locale

@Composable
internal fun Pill(text:String,color:Color=MaterialTheme.colorScheme.primary){
    Surface(shape=RoundedCornerShape(50),color=color.copy(alpha=0.12f)){
        Text(text,Modifier.padding(horizontal=8.dp,vertical=4.dp),style=MaterialTheme.typography.labelMedium,color=color)
    }
}

@Composable
internal fun ParcelImage(p:Parcel,size:Int=54){
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment=Alignment.Center
    ){
        val context=LocalContext.current
        val image=remember(p.image){ ParcelParser.safeImage(p.image) }
        val request=remember(context,image,size){
            coil.request.ImageRequest.Builder(context).data(image).size(if(size<=36) 120 else 220).crossfade(false).build()
        }
        if(image.isNotEmpty()) AsyncImage(request,
            contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        else Text(p.company.take(2).ifBlank{"包裹"},style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Meta(text:String){
    if(text.isNotBlank()) Text(text,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ParcelTags(p:Parcel){
    FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
        if(p.friend) Pill("亲友件",MaterialTheme.colorScheme.tertiary)
        if(p.sent) Pill("寄件")
        if(p.channels.size>1) Pill(p.channels.joinToString("+"){it.label})
        if(p.sourceName.isNotBlank()) Pill(if(p.sourceName=="末端非淘包裹") "非淘包裹" else p.sourceName)
    }
}

@Composable
internal fun PickupCard(p:Parcel, enabled:Boolean=true){
    val context=LocalContext.current
    if(!p.sent && !p.signed && (p.pickup.isNotBlank()||p.codeHidden)){
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.primaryContainer){
            Row(Modifier.fillMaxWidth().then(if(enabled && p.pickup.isNotBlank())
                Modifier.clickable(onClickLabel="复制取件码"){copy(context,p.pickup)} else Modifier).padding(12.dp),
                verticalAlignment=Alignment.CenterVertically){
                Text(if(p.pickup.isNotBlank() && enabled) "取件码 · 点按复制" else "取件码",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onPrimaryContainer)
                Text(if(p.pickup.isNotBlank()) p.pickup else "见短信 / 菜鸟 App",
                    fontWeight=FontWeight.Bold,
                    style=if(p.pickup.isNotBlank()) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                    color=MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun ParcelCard(p:Parcel,onClick:()->Unit,onLong:()->Unit,compact:Boolean=false,note:String="",choosing:Boolean=false,checked:Boolean=false){
    Card(Modifier.fillMaxWidth().combinedClickable(onClick=onClick,onLongClick=onLong),
        shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
        if(compact&&p.signed){
            Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                if(choosing)Checkbox(checked,{onClick()},enabled=p.mailNo.isNotBlank())
                ParcelImage(p,36)
                Column(Modifier.weight(1f)){
                    Text(p.title.ifBlank{p.company+"包裹"},maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                    Meta(p.company+" · "+p.displayNumber)
                    if(note.isNotBlank())Meta("备注 · "+note)
                }
                Text("已签收",style=MaterialTheme.typography.labelSmall)
            }
        }else Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                if(choosing)Checkbox(checked,{onClick()},enabled=p.mailNo.isNotBlank())
                val color=when {
                    p.signed -> MaterialTheme.colorScheme.onSurfaceVariant
                    p.arrived -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.primary
                }
                Text(if(p.arrived) "待取件" else p.label,color=color,maxLines=1,overflow=TextOverflow.Ellipsis,
                    fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                Meta(if(p.signed) p.signedSortKey else p.updated)
                Spacer(Modifier.width(8.dp))
                Text("›",style=MaterialTheme.typography.titleLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ParcelTags(p)
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                ParcelImage(p)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text(p.title.ifBlank{p.company.ifBlank{"快递"}+"包裹"},style=MaterialTheme.typography.titleSmall,
                        fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(p.shop.isNotBlank()) Meta("店铺 · "+p.shop)
                    if(p.sender.isNotBlank()) Meta("寄件方 · "+p.sender)
                    Meta(listOf(p.company,p.displayNumber).filter{it.isNotBlank()}.joinToString(" · "))
                }
            }
            if(note.isNotBlank()) Meta("备注 · "+note)
            if(p.recipient.isNotBlank()) Meta("收件人 · "+p.recipient)
            if(p.station.isNotBlank()) Meta("驿站 · "+p.station)
            Meta(p.route)
            if(p.boxSpot.isNotBlank()) Meta("格口 · "+p.boxSpot)
            if(p.eta.isNotBlank() && !p.arrived && !p.signed) Meta("预计送达 · "+p.eta)
            PickupCard(p,enabled=!choosing)
            if(p.latest.isNotBlank()&&!p.signed) Text(p.latest,maxLines=2,overflow=TextOverflow.Ellipsis,
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun TraceTimeline(nodes:List<TraceNode>,onCopy:(String)->Unit){
    Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
        Column(Modifier.padding(14.dp)){
            nodes.forEachIndexed{index,node->
                key(index,node.time,node.text){
                    var expanded by remember{mutableStateOf(false)}
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Box(Modifier.width(20.dp).fillMaxHeight(),contentAlignment=Alignment.TopCenter){
                            if(index<nodes.lastIndex) Box(Modifier.padding(top=12.dp).width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                            Box(Modifier.size(18.dp).background(MaterialTheme.colorScheme.surface,CircleShape),contentAlignment=Alignment.Center){
                                Box(Modifier.size(if(index==0) 12.dp else 8.dp).background(if(index==0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,CircleShape))
                            }
                        }
                        Column(Modifier.weight(1f).combinedClickable(onClick={expanded=!expanded},onLongClick={onCopy(node.time+"\n"+node.text)})
                            .padding(bottom=if(index==nodes.lastIndex) 2.dp else 18.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                            if(index==0) Text("最新动态",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                            Meta(node.time)
                            Text(node.text,style=MaterialTheme.typography.bodyMedium,
                                color=if(index==0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines=if(expanded) Int.MAX_VALUE else if(index==0) 5 else 3,overflow=TextOverflow.Ellipsis)
                            if(node.text.length>24||node.text.contains('\n')) TextButton(onClick={expanded=!expanded},contentPadding=PaddingValues(0.dp)){
                                Text(if(expanded) "收起" else "展开全文",style=MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun FieldCard(title:String,fields:List<Pair<String,String>>,onCopy:(String)->Unit){
    if(fields.isEmpty()) return
    Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
    Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
        Column(Modifier.padding(horizontal=14.dp)){
            fields.forEachIndexed{index,(label,value)->
                Column(Modifier.fillMaxWidth().combinedClickable(onClick={onCopy(value)},onLongClick={onCopy(value)})
                    .padding(vertical=11.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Meta(label)
                    Text(value,style=MaterialTheme.typography.bodyMedium)
                }
                if(index<fields.lastIndex) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DetailScreen(original:Parcel,onBack:()->Unit){
    val c=LocalContext.current
    var trace by remember(original.id){mutableStateOf<Trace?>(null)}
    var error by remember(original.id){mutableStateOf("")}
    var loading by remember(original.id){mutableStateOf(true)}
    var retry by remember(original.id){mutableIntStateOf(0)}
    LaunchedEffect(original.id,retry){
        loading=true;error=""
        try{trace=ParcelRepository.trace(c,original.mailNo,original.channels,force=retry>0,orderId=original.orderId)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=message(e)}
        finally{loading=false}
    }
    val p=trace?.shipment?.enrich(original) ?: original
    val deliveryFields=setOf("收件地址","驿站","驿站地址","驿站电话","快递员电话","驿站营业")
    val headerFields=setOf("运单号","状态","商品","快递公司","取件码","线路")
    Scaffold(containerColor=MaterialTheme.colorScheme.background,topBar={TopAppBar(title={Text("包裹详情")},navigationIcon={TextButton(onClick=onBack){Text("返回")}})}){padding->
        LazyColumn(Modifier.padding(padding).fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            item{
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        Pill(p.label)
                        DeliveryProgress(p)
                        ParcelTags(p)
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            ParcelImage(p,64)
                            Column(Modifier.weight(1f)){
                                Text(p.title.ifBlank{p.company.ifBlank{"快递"}+"包裹"},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                Meta(p.company)
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(p.displayNumber,Modifier.weight(1f),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodyMedium)
                            if(p.mailNo.isNotBlank()) TextButton(onClick={copy(c,p.mailNo)}){Text("复制")}
                        }
                        Meta(p.route)
                        if(p.signed) Meta(p.signedAt.takeIf{it.isNotBlank()}?.let{"签收 · "+it}.orEmpty())
                        PickupCard(p)
                    }
                }
            }
            trace?.detail?.let{detail->item{FieldCard("顺丰运单详情",detail.fields()){copy(c,it)}}}
            item{Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("物流轨迹",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                TextButton(enabled=!loading,onClick={retry++}){Text("刷新轨迹")}
            }}
            if(loading) item{Row(Modifier.padding(8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){CircularProgressIndicator(Modifier.size(20.dp));Meta("正在获取物流轨迹…")}}
            if(error.isNotBlank()) item{
                Text(error,color=MaterialTheme.colorScheme.error)
            }
            if(!loading&&error.isBlank()&&trace?.nodes.orEmpty().isEmpty()) item{Meta("暂无物流轨迹")}
            if(trace?.nodes.orEmpty().isNotEmpty()) item{TraceTimeline(trace?.nodes.orEmpty()){copy(c,it)}}
            item{FieldCard("包裹信息",p.fields().filter{it.first !in deliveryFields && it.first !in headerFields}){copy(c,it)}}
            item{FieldCard("配送与联系",p.fields().filter{it.first in deliveryFields}){copy(c,it)}}
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AccountScreen(
    accounts:Set<Channel>,states:Map<Channel,AccountState>,busy:Boolean,background:Boolean,
    updated:Long,lastSync:Map<Channel,Long>,pending:Set<Channel>,compact:Boolean,groupStations:Boolean,onCompact:(Boolean)->Unit,onGroupStations:(Boolean)->Unit,
    onRefresh:(Channel?,Boolean)->Unit,onBack:()->Unit,onLogin:(Channel)->Unit,
    onBackground:(Boolean)->Unit,onLogout:(Channel)->Unit
){
    Scaffold(containerColor=MaterialTheme.colorScheme.background,topBar={TopAppBar(title={Text("账号管理")},navigationIcon={TextButton(onClick=onBack){Text("返回")}})}){padding->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)){
            Text("已连接 "+accounts.size+" 个账号",style=MaterialTheme.typography.titleMedium)
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val c=LocalContext.current.applicationContext
            for(ch in Channel.entries.sortedByDescending{it in accounts}){
                val connected=ch in accounts
                val name=if(ch==Channel.JD) "京东" else ch.title
                val color=when(ch){
                    Channel.TAOBAO -> Color(0xFFE86D21)
                    Channel.JD -> Color(0xFFC81E1E)
                    Channel.ZTO -> Color(0xFF347BC5)
                    Channel.YTO -> Color(0xFF8661C5)
                    Channel.FC -> Color(0xFF168566)
                    Channel.SF -> MaterialTheme.colorScheme.onSurface
                    Channel.PDD,Channel.HW -> Color(0xFFDC4544)
                    Channel.MI -> Color(0xFFEF7028)
                }
                val mark=ch.label.take(1)
                val phone=remember(accounts,ch){if(connected && ch in setOf(Channel.ZTO,Channel.YTO,Channel.FC))CarrierCredentials.load(c,ch)?.phone.orEmpty() else ""}
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            PlatformMark(mark,color)
                            Column(Modifier.weight(1f)){
                                Text(name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                Meta(when(ch){
                                    Channel.TAOBAO -> "淘宝账号 · 菜鸟包裹"
                                    Channel.JD -> "京东快递 · 商城订单 · 取件码"
                                    Channel.FC -> "待取件 · 取件码 · 格口"
                                    Channel.SF -> "收件 · 轨迹 · 运单详情"
                                    Channel.ZTO -> "密码或官网短信 · 收件 · 寄件"
                                    Channel.YTO -> "独立账号 · 收件 · 寄件"
                                    else -> "商城订单 · 物流轨迹"
                                })
                                lastSync[ch]?.takeIf{it>0}?.let{Meta("上次同步 "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.CHINA).format(java.util.Date(it)))}
                                if(phone.length==11)Meta(phone.take(3)+"****"+phone.takeLast(4))
                            }
                            val state=states[ch]?:AccountState.NOT_LOGGED_IN
                            Pill(if(ch in pending)"同步中" else state.label,when(state){AccountState.EXPIRED,AccountState.FAILED->MaterialTheme.colorScheme.error;AccountState.VERIFIED->MaterialTheme.colorScheme.secondary;else->MaterialTheme.colorScheme.onSurfaceVariant})
                        }
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Button(onClick={onLogin(ch)},enabled=!busy,modifier=Modifier.weight(1f)){Text(if(connected) "重新登录" else "登录账号")}
                            if(connected)OutlinedButton(onClick={onLogout(ch)},enabled=!busy){Text("退出",color=MaterialTheme.colorScheme.error)}
                        }
                        if(connected&&states[ch]!=AccountState.EXPIRED){
                            if(ch==Channel.JD && !WebAccounts.hasOrders(c,WebAccounts.id(c,ch))){
                                TextButton(enabled=!busy,onClick={
                                    WebAccounts.enableOrders(c)
                                    onRefresh(ch,false)
                                }){Text("开启京东商城订单同步（最多 30 单）")}
                            }
                            TextButton(onClick={onRefresh(ch,false)},enabled=!busy){Text("仅同步"+ch.label)}
                        }
                    }
                }
            }
            Text("包裹同步",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text("后台刷新与到站通知",style=MaterialTheme.typography.titleSmall)
                            Meta("系统调度约每 30 分钟，不能保证准时。")
                        }
                        Switch(checked=background,onCheckedChange=onBackground,enabled=!busy)
                    }
                    if (background) {
                        var preview by remember { mutableStateOf(ParcelNotifications.preview(c)) }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){
                                Text("通知显示取件详情",style=MaterialTheme.typography.titleSmall)
                                Meta("通知可能展示商品、取件码和驿站，请留意锁屏设置。")
                            }
                            Switch(checked=preview,onCheckedChange={preview=it;ParcelNotifications.setPreview(c,it)})
                        }
                    }
                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    if(updated>0)Meta("最近同步："+java.text.SimpleDateFormat("MM月dd日 HH:mm",Locale.CHINA).format(java.util.Date(updated)))
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OutlinedButton(onClick={onRefresh(null,false)},enabled=!busy && accounts.isNotEmpty()){Text("同步全部账号")}
                        if(Channel.ZTO in accounts) OutlinedButton(onClick={onRefresh(null,true)},enabled=!busy){Text("180 天")}
                    }
                }
            }
            if(Channel.ZTO in accounts) Meta("「180 天」同步全部账号，并补查中通近 180 天历史。")
            Text("浏览偏好",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(16.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){Text("紧凑显示已签收包裹",Modifier.weight(1f));Switch(compact,onCompact)}
                    Row(verticalAlignment=Alignment.CenterVertically){Text("待取件按驿站分组",Modifier.weight(1f));Switch(groupStations,onGroupStations)}
                }
            }
            Text("隐私与安全",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Meta("网页登录信息保存在本机，各平台独立存储。中通、圆通和丰巢凭据由 Android Keystore 加密保护。")
        }
    }
}

@Composable internal fun PlatformMark(mark:String,color:Color){
    Box(Modifier.size(46.dp).background(color.copy(alpha=.14f),RoundedCornerShape(13.dp)),contentAlignment=Alignment.Center){
        Text(mark,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,color=color)
    }
}

