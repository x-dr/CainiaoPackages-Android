package io.github.xdr.cainiaopackages

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private const val LOGIN_URL="https://h5.m.taobao.com/mlapp/olist.html"

class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme=if(isSystemInDarkTheme()) darkColorScheme(
                primary=Color(0xFF9CC8FF), secondary=Color(0xFFAEC7E8)
            ) else lightColorScheme(
                primary=Color(0xFF1767C9), secondary=Color(0xFF44617F),
                background=Color(0xFFF4F6F9), surface=Color(0xFFFCFCFF),
                surfaceVariant=Color(0xFFE7EDF5)
            )){
                Surface(Modifier.fillMaxSize()){ParcelApp()}
            }
        }
    }
}
private fun copy(c:Context,value:String){
    if(value.isBlank()) return
    (c.getSystemService(ClipboardManager::class.java) ?: return).setPrimaryClip(ClipData.newPlainText("包裹信息",value))
    if(Build.VERSION.SDK_INT<33) Toast.makeText(c,"已复制",Toast.LENGTH_SHORT).show()
}
private fun message(e:Exception)=when(e){is SessionRequired->e.message.orEmpty();is CarrierSessionRequired->e.message.orEmpty();is ApiFailure->e.message.orEmpty();else->"网络或本地数据异常，请稍后重试"}
private enum class Tab(val label:String,val channel:Channel?=null){ALL("全部"),TAOBAO("淘宝",Channel.TAOBAO),ZTO("中通",Channel.ZTO),YTO("圆通",Channel.YTO),READY("待取"),TRANSIT("运输"),SIGNED("签收"),FRIEND("亲友"),SENT("寄件"),MANUAL("手动")}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParcelApp(){
    val activityContext=LocalContext.current
    val c=activityContext.applicationContext
    val scope=rememberCoroutineScope()
    var snapshot by remember{mutableStateOf<Snapshot?>(null)}
    var login by remember{mutableStateOf(false)}
    var account by remember{mutableStateOf(false)}
    var confirmLogout by remember{mutableStateOf<Channel?>(null)}
    var carrierLogin by remember{mutableStateOf<Channel?>(null)}
    var queryOpen by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf<Parcel?>(null)}
    var copyParcel by remember{mutableStateOf<Parcel?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var tab by remember{mutableStateOf(Tab.ALL)}
    var search by remember{mutableStateOf("")}
    var filters by remember{mutableStateOf<Filters>(emptyMap())}
    var showFilters by remember{mutableStateOf(false)}
    var accounts by remember{mutableStateOf(ParcelRepository.accounts(c))}
    var states by remember{mutableStateOf(ParcelRepository.states(c))}
    val prefs=remember{c.getSharedPreferences("settings",Context.MODE_PRIVATE)}
    var compact by remember{mutableStateOf(prefs.getBoolean("compact",false))}
    var stationGrouping by remember{mutableStateOf(prefs.getBoolean("stationGrouping",false))}
    var choosing by remember{mutableStateOf(false)}
    var chosen by remember{mutableStateOf<List<String>>(emptyList())}
    var noteParcel by remember{mutableStateOf<Parcel?>(null)}
    var noteText by remember{mutableStateOf("")}
    var confirmArchive by remember{mutableStateOf(false)}
    fun toggle(no:String){
        val key=AccountPolicy.normalized(no)
        chosen=if(chosen.any{AccountPolicy.normalized(it)==key})chosen.filter{AccountPolicy.normalized(it)!=key}else AccountPolicy.numbers(chosen+no)
    }
    fun stopChoosing(){choosing=false;chosen=emptyList()}
    LaunchedEffect(accounts){stopChoosing();noteParcel=null}
    val loggedIn=accounts.isNotEmpty()
    var background by remember{mutableStateOf(ParcelNotifications.enabled(c))}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ }
    fun refresh(channel:Channel?=null,full:Boolean=false){
        if(busy) return
        busy=true;error=""
        scope.launch{
            try{
                snapshot=ParcelRepository.refresh(c,channel,full){progress->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main){snapshot=progress;states=ParcelRepository.states(c)}
                }
                accounts=ParcelRepository.accounts(c);error=snapshot?.warnings.orEmpty().joinToString("\n")
            }
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=message(e);accounts=ParcelRepository.accounts(c);snapshot=ParcelRepository.cached(c)}
            finally{busy=false;states=ParcelRepository.states(c)}
        }
    }
    LaunchedEffect(Unit){snapshot=ParcelRepository.cached(c);if(loggedIn) refresh()}
    BackHandler(login||carrierLogin!=null||queryOpen||selected!=null||account||choosing){when{login->{login=false;accounts=ParcelRepository.accounts(c);snapshot=ParcelRepository.cached(c)};carrierLogin!=null->carrierLogin=null;queryOpen->queryOpen=false;selected!=null->selected=null;account->account=false;choosing->stopChoosing()}}
    carrierLogin?.let{ch->
        CarrierLoginScreen(ch,onCancel={carrierLogin=null},onDone={
            carrierLogin=null;accounts=ParcelRepository.accounts(c);snapshot=ParcelRepository.cached(c)
            filters=emptyMap();tab=Tab.ALL;refresh()
        });return
    }
    if(login){
        LoginScreen(onCancel={login=false;accounts=ParcelRepository.accounts(c);snapshot=ParcelRepository.cached(c)},onDone={
            CookieManager.getInstance().flush()
            SessionLedger.reset(c,Channel.TAOBAO)
            accounts=ParcelRepository.accounts(c)
            snapshot=ParcelRepository.cached(c)
            filters=emptyMap();tab=Tab.ALL;login=false
            if(Channel.TAOBAO in accounts) refresh() else error="未检测到淘宝登录状态，请在官方网页完成登录"
        })
        return
    }
    if(queryOpen){
        QueryScreen(snapshot?.manual.orEmpty(),onBack={queryOpen=false},onQuery={no->
            val result=ParcelRepository.manual(c,no);snapshot=result.first;result.second
        },onRemove={no->scope.launch{snapshot=ParcelRepository.update(c){it.copy(manual=it.manual.filter{m->m.mailNo!=no})}}})
        return
    }
    selected?.let{p->DetailScreen(p,onBack={selected=null});return}
    if(account){
        AccountScreen(
            accounts=accounts.keys, states=states, busy=busy, background=background,updated=snapshot?.updated?:0,
            compact=compact, groupStations=stationGrouping,
            onCompact={compact=it;prefs.edit().putBoolean("compact",it).apply()},
            onGroupStations={stationGrouping=it;prefs.edit().putBoolean("stationGrouping",it).apply()},
            onRefresh={channel,full->refresh(channel,full)},
            onBack={account=false},
            onLogin={ch->if(ch==Channel.TAOBAO)login=true else carrierLogin=ch},
            onBackground={enabled->
                background=enabled;ParcelNotifications.setEnabled(c,enabled)
                if(enabled&&Build.VERSION.SDK_INT>=33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onLogout={confirmLogout=it}
        )
        confirmLogout?.let{ch->AlertDialog(
            onDismissRequest={confirmLogout=null},
            title={Text("退出"+ch.label+"登录？")},
            text={Text("将停止此渠道同步并清理其本地缓存。其他渠道保持登录。")},
            dismissButton={TextButton(onClick={confirmLogout=null}){Text("取消")}},
            confirmButton={TextButton(onClick={
                confirmLogout=null;busy=true
                scope.launch{
                    try{
                        ParcelRepository.logout(c,ch);accounts=ParcelRepository.accounts(c);states=ParcelRepository.states(c);snapshot=ParcelRepository.cached(c);filters=emptyMap();error=""
                        if(accounts.isEmpty()){ParcelNotifications.setEnabled(c,false);background=false}
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){error=message(e)}
                    finally{busy=false}
                }
            }){Text("退出登录",color=MaterialTheme.colorScheme.error)}}
        )}
        if(error.isNotBlank()) AlertDialog(onDismissRequest={error=""},title={Text("提示")},text={Text(error)},confirmButton={TextButton(onClick={error=""}){Text("确定")}})
        return
    }
    val notes=snapshot?.notes.orEmpty()
    val all=snapshot?.parcels.orEmpty().filter{!it.signed||(it.id !in snapshot?.archived.orEmpty()&&it.mailNo !in snapshot?.archived.orEmpty())}
    val searched=all.filter{p->search.isBlank()||(p.searchable+notes[p.id].orEmpty()).any{it.contains(search.trim(),true)}}
    val filtered=searched.filter(filters::matches)
    fun forTab(t:Tab):List<Parcel> = when(t){
        Tab.ALL->filtered.filter{!it.sent}.sortedWith(compareBy<Parcel>{if(it.arrived) 0 else if(!it.signed) 1 else 2}.thenByDescending{it.updated})
        Tab.TAOBAO,Tab.ZTO,Tab.YTO->filtered.filter{t.channel in it.channels}.sortedByDescending{it.updated}
        Tab.SENT->filtered.filter{it.sent}.sortedByDescending{it.updated}
        Tab.READY->filtered.filter{it.arrived&&!it.sent}.sortedByDescending{it.updated}
        Tab.TRANSIT->filtered.filter{!it.arrived&&!it.signed&&!it.sent}.sortedByDescending{it.updated}
        Tab.SIGNED->filtered.filter{it.signed&&!it.sent}.sortedByDescending{it.signedAt}
        Tab.FRIEND->filtered.filter{it.friend&&!it.sent}.sortedByDescending{it.updated}
        Tab.MANUAL->emptyList()
    }
    val visibleNumbers=AccountPolicy.numbers(if(tab==Tab.MANUAL)snapshot?.manual.orEmpty().map{it.mailNo} else forTab(tab).map{it.mailNo})
    val selectedKeys=chosen.map(AccountPolicy::normalized).toSet()
    val allSelected=visibleNumbers.isNotEmpty()&&visibleNumbers.all{AccountPolicy.normalized(it) in selectedKeys}
    val pickupCodes=AccountPolicy.codes(chosen,snapshot?.parcels.orEmpty())
    val archivable=AccountPolicy.archived(chosen,snapshot?.parcels.orEmpty())
    Scaffold(
        topBar={TopAppBar(title={Text(if(choosing)"已选 "+chosen.size else "我的快递",fontWeight=FontWeight.Bold)},actions={
            if(choosing){
                TextButton(onClick={stopChoosing()}){Text("取消")}
                TextButton(onClick={
                    chosen=if(allSelected)chosen.filter{n->visibleNumbers.none{AccountPolicy.normalized(it)==AccountPolicy.normalized(n)}} else AccountPolicy.numbers(chosen+visibleNumbers)
                },enabled=visibleNumbers.isNotEmpty()){Text(if(allSelected)"取消全选" else "全选")}
            }else{
                TextButton(onClick={account=true},enabled=!busy){Text(if(states.values.any{it==AccountState.EXPIRED})"账号 !" else "账号")}
                TextButton(onClick={choosing=true}){Text("多选")}
                TextButton(onClick={queryOpen=true}){Text("查件")}
                TextButton(onClick={refresh()},enabled=!busy){Text("刷新")}
            }
        })},
        bottomBar={
            if(choosing) Surface(tonalElevation=3.dp){
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(4.dp),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={chosen=emptyList()}){Text("清空")}
                    Button(onClick={copy(c,chosen.joinToString("\n"));stopChoosing()},enabled=chosen.isNotEmpty()){Text("复制单号")}
                    TextButton(onClick={copy(c,pickupCodes.joinToString("\n"));stopChoosing()},enabled=pickupCodes.isNotEmpty()){Text("取件码")}
                    TextButton(onClick={confirmArchive=true},enabled=archivable.isNotEmpty()&&!busy){Text("归档")}
                }
            }
        }
    ){padding->
        Column(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)){
            OutlinedTextField(search,{search=it},singleLine=true,label={Text("运单号 / 商品 / 店铺 / 收件人")},
                modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),trailingIcon={
                    TextButton(onClick={showFilters=true},enabled=tab!=Tab.MANUAL){Text("筛选"+if(filters.isEmpty()) "" else " · "+filters.values.sumOf{it.size})}
                })
            Surface(
                modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp),
                shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceVariant
            ){
                Row(Modifier.padding(4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    listOf(Tab.ALL,Tab.TAOBAO,Tab.ZTO,Tab.YTO).forEach{t->
                        Surface(
                            onClick={tab=t},modifier=Modifier.weight(1f).semantics{this.selected=t==tab},
                            shape=RoundedCornerShape(12.dp),
                            color=if(t==tab) MaterialTheme.colorScheme.surface else Color.Transparent
                        ){
                            Column(Modifier.padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Text(t.label+if(t.channel?.let{states[it]}==AccountState.EXPIRED)" !" else "",style=MaterialTheme.typography.titleSmall,color=if(t.channel?.let{states[it]}==AccountState.EXPIRED) MaterialTheme.colorScheme.error else if(t==tab) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(forTab(t).size.toString(),style=MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=2.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Tab.entries.filter{it!=Tab.ALL&&it.channel==null}.forEach{t->FilterChip(selected=t==tab,onClick={tab=t},label={Text(t.label+" "+if(t==Tab.MANUAL) snapshot?.manual.orEmpty().size else forTab(t).size)})}
            }
            if(filters.isNotEmpty()&&tab!=Tab.MANUAL) Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                Text("已筛选 "+filtered.size+" 件",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={filters=emptyMap()}){Text("清除筛选")}
            }
            if(error.isNotBlank()) Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                Text(error,Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={error=""}){Text("关闭")}
            }
            if(!loggedIn||(tab.channel!=null&&tab.channel !in accounts)) Button(onClick={account=true},modifier=Modifier.padding(horizontal=16.dp,vertical=4.dp),enabled=!busy){Text("管理登录账号")}
            PullToRefreshBox(isRefreshing=busy,onRefresh={refresh()},modifier=Modifier.weight(1f)){
                LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(tab==Tab.MANUAL){
                        item{OutlinedButton(onClick={queryOpen=true},modifier=Modifier.fillMaxWidth()){Text("添加手动查件")}}
                        items(snapshot?.manual.orEmpty(),key={it.mailNo}){m->
                            Card(onClick={if(choosing)toggle(m.mailNo) else queryOpen=true},modifier=Modifier.fillMaxWidth()){
                                if(choosing) Checkbox(AccountPolicy.normalized(m.mailNo) in selectedKeys,{toggle(m.mailNo)})
                                Column(Modifier.padding(14.dp)){Text(m.mailNo,fontFamily=FontFamily.Monospace);Text(m.trace.company+" "+m.trace.status);Text(m.trace.nodes.firstOrNull()?.text.orEmpty(),maxLines=2)}
                            }
                        }
                    }else{
                        val visible=forTab(tab)
                        if(visible.isEmpty()&&!busy) item{Text(if(loggedIn) "暂无匹配包裹，下拉刷新试试" else "登录后同步你的包裹",Modifier.padding(16.dp))}
                        val ready=visible.filter{!it.sent&&it.arrived}
                        val pickup=if(stationGrouping)ready.groupBy{it.station.ifBlank{"未识别驿站"}}.toSortedMap().toList() else listOf("待取件" to ready)
                        val groups=if(tab==Tab.ALL||tab.channel!=null)pickup+listOf("运输中" to visible.filter{!it.sent&&!it.signed&&!it.arrived},"已签收" to visible.filter{!it.sent&&it.signed},"我寄出的" to visible.filter{it.sent})
                            else if(tab==Tab.READY&&stationGrouping)pickup else listOf("" to visible)
                        for((label,ps) in groups)if(ps.isNotEmpty()){
                            if(label.isNotEmpty())item{Text(label+"（"+ps.size+"）",Modifier.padding(start=4.dp),fontWeight=FontWeight.SemiBold)}
                            items(ps,key={it.id}){p->ParcelCard(p,{if(choosing)toggle(p.mailNo) else selected=p},{if(choosing)toggle(p.mailNo) else copyParcel=p},
                                compact=compact,note=notes[p.id].orEmpty(),choosing=choosing,checked=AccountPolicy.normalized(p.mailNo) in selectedKeys)}
                        }
                        if(tab==Tab.SIGNED&&snapshot?.archived.orEmpty().isNotEmpty()) item{
                            OutlinedButton(onClick={scope.launch{snapshot=ParcelRepository.update(c){it.copy(archived=emptySet())}}}){Text("恢复归档")}
                        }
                    }
                }
            }
        }
    }
    if(showFilters) FilterSheet(searched.filter{tab.channel==null||tab.channel in it.channels},filters,{showFilters=false},{filters=it;if(tab.channel==null) tab=Tab.ALL;showFilters=false})
    copyParcel?.let{p->AlertDialog(onDismissRequest={copyParcel=null},title={Text("复制包裹信息")},text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){
            TextButton(onClick={choosing=true;chosen=AccountPolicy.numbers(chosen+p.mailNo);copyParcel=null}){Text("多选运单号")}
            TextButton(onClick={noteText=notes[p.id].orEmpty();noteParcel=p;copyParcel=null}){Text("编辑备注")}
            p.fields().forEach{(label,value)->TextButton(onClick={copy(c,value);copyParcel=null}){Text("复制"+label)}}
            TextButton(onClick={copy(c,p.fields().joinToString("\n"){it.first+"："+it.second});copyParcel=null}){Text("复制包裹摘要")}
            if(p.signed) TextButton(onClick={scope.launch{snapshot=ParcelRepository.update(c){it.copy(archived=it.archived+p.id)}};copyParcel=null}){Text("归档隐藏")}
        }
    },confirmButton={TextButton(onClick={copyParcel=null}){Text("关闭")}})}
    noteParcel?.let{p->AlertDialog(onDismissRequest={noteParcel=null},title={Text("包裹备注")},
        text={OutlinedTextField(noteText,{noteText=it.take(160)},label={Text("最多160字")})},
        confirmButton={TextButton(onClick={
            val value=noteText.trim();val key=snapshot?.account
            scope.launch{snapshot=ParcelRepository.update(c){s->if(s.account!=key)s else s.copy(notes=if(value.isEmpty())s.notes-p.id else s.notes+(p.id to value))}}
            noteParcel=null
        }){Text("保存")}},dismissButton={TextButton(onClick={noteParcel=null}){Text("取消")}})}
    if(confirmArchive) AlertDialog(onDismissRequest={confirmArchive=false},title={Text("归档已签收包裹？")},
        text={Text("仅隐藏所选已签收件，可在签收分类恢复。")},
        confirmButton={TextButton(onClick={
            val ids=archivable;val key=snapshot?.account
            scope.launch{snapshot=ParcelRepository.update(c){s->if(s.account!=key)s else s.copy(archived=s.archived+ids)}}
            confirmArchive=false;stopChoosing()
        }){Text("归档")}},dismissButton={TextButton(onClick={confirmArchive=false}){Text("取消")}})
}

@Composable
private fun Pill(text:String,color:Color=MaterialTheme.colorScheme.primary){
    Surface(shape=RoundedCornerShape(50),color=color.copy(alpha=0.12f)){
        Text(text,Modifier.padding(horizontal=8.dp,vertical=4.dp),style=MaterialTheme.typography.labelMedium,color=color)
    }
}

@Composable
private fun ParcelImage(p:Parcel,size:Int=54){
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment=Alignment.Center
    ){
        if(p.image.startsWith("https://",ignoreCase=true)) AsyncImage(
            coil.request.ImageRequest.Builder(LocalContext.current).data(p.image).size(220).crossfade(false).build(),
            contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        else Text("包裹",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Meta(text:String){
    if(text.isNotBlank()) Text(text,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParcelTags(p:Parcel){
    FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
        if(p.friend) Pill("亲友件",MaterialTheme.colorScheme.tertiary)
        if(p.sent) Pill("寄件")
        if(p.channels.size>1) Pill(p.channels.joinToString("+"){it.label})
        if(p.sourceName.isNotBlank()) Pill(if(p.sourceName=="末端非淘包裹") "非淘包裹" else p.sourceName)
    }
}

@Composable
private fun PickupCard(p:Parcel){
    if(!p.signed && (p.pickup.isNotBlank()||p.codeHidden)){
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.primaryContainer){
            Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                Text("取件码",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onPrimaryContainer)
                Text(if(p.pickup.isNotBlank()) p.pickup else "见短信 / 菜鸟 App",
                    fontWeight=FontWeight.Bold,
                    style=if(p.pickup.isNotBlank()) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                    color=MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun ParcelCard(p:Parcel,onClick:()->Unit,onLong:()->Unit,compact:Boolean=false,note:String="",choosing:Boolean=false,checked:Boolean=false){
    Card(Modifier.fillMaxWidth().combinedClickable(onClick=onClick,onLongClick=onLong),
        shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
        if(compact&&p.signed){
            Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                if(choosing)Checkbox(checked,{onClick()})
                ParcelImage(p,36)
                Column(Modifier.weight(1f)){
                    Text(p.title.ifBlank{p.company+"包裹"},maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                    Meta(p.company+" · "+p.mailNo)
                    if(note.isNotBlank())Meta("备注 · "+note)
                }
                Text("已签收",style=MaterialTheme.typography.labelSmall)
            }
        }else Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                if(choosing)Checkbox(checked,{onClick()})
                Text(p.label,color=if(p.signed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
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
                    Meta(listOf(p.company,p.mailNo).filter{it.isNotBlank()}.joinToString(" · "))
                }
            }
            if(note.isNotBlank()) Meta("备注 · "+note)
            if(p.recipient.isNotBlank()) Meta("收件人 · "+p.recipient)
            if(p.station.isNotBlank()) Meta("驿站 · "+p.station)
            Meta(p.route)
            if(p.signedAt.isNotBlank()&&p.signed) Meta("签收 · "+p.signedAt)
            else if(p.updated.isNotBlank()) Meta("更新 · "+p.updated)
            PickupCard(p)
            if(p.latest.isNotBlank()&&!p.signed) Text(p.latest,maxLines=2,overflow=TextOverflow.Ellipsis,
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun TraceTimeline(nodes:List<TraceNode>,onCopy:(String)->Unit){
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
@Composable private fun FieldCard(title:String,fields:List<Pair<String,String>>,onCopy:(String)->Unit){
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
@Composable private fun DetailScreen(p:Parcel,onBack:()->Unit){
    val c=LocalContext.current
    var trace by remember(p.mailNo){mutableStateOf<Trace?>(null)}
    var error by remember(p.mailNo){mutableStateOf("")}
    var loading by remember(p.mailNo){mutableStateOf(true)}
    var retry by remember(p.mailNo){mutableIntStateOf(0)}
    LaunchedEffect(p.mailNo,retry){
        loading=true;error=""
        try{trace=ParcelRepository.trace(c,p.mailNo,p.channels,force=retry>0)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=message(e)}
        finally{loading=false}
    }
    val deliveryFields=setOf("收件地址","驿站","驿站地址","驿站电话","快递员电话","驿站营业")
    val headerFields=setOf("运单号","状态","商品","快递公司","取件码","线路")
    Scaffold(containerColor=MaterialTheme.colorScheme.background,topBar={TopAppBar(title={Text("包裹详情")},navigationIcon={TextButton(onClick=onBack){Text("返回")}})}){padding->
        LazyColumn(Modifier.padding(padding).fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            item{
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        Pill(p.label)
                        ParcelTags(p)
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            ParcelImage(p,64)
                            Column(Modifier.weight(1f)){
                                Text(p.title.ifBlank{p.company.ifBlank{"快递"}+"包裹"},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                Meta(p.company)
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(p.mailNo,Modifier.weight(1f),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodyMedium)
                            TextButton(onClick={copy(c,p.mailNo)}){Text("复制")}
                        }
                        Meta(p.route)
                        if(p.signed) Meta(p.signedAt.takeIf{it.isNotBlank()}?.let{"签收 · "+it}.orEmpty())
                        PickupCard(p)
                    }
                }
            }
            item{Text("物流轨迹",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)}
            if(loading) item{Row(Modifier.padding(8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){CircularProgressIndicator(Modifier.size(20.dp));Meta("正在获取物流轨迹…")}}
            if(error.isNotBlank()) item{
                Text(error,color=MaterialTheme.colorScheme.error)
                TextButton(onClick={retry++}){Text("重新加载")}
            }
            if(!loading&&error.isBlank()&&trace?.nodes.orEmpty().isEmpty()) item{Meta("暂无物流轨迹")}
            if(trace?.nodes.orEmpty().isNotEmpty()) item{TraceTimeline(trace?.nodes.orEmpty()){copy(c,it)}}
            item{FieldCard("包裹信息",p.fields().filter{it.first !in deliveryFields && it.first !in headerFields}){copy(c,it)}}
            item{FieldCard("配送与联系",p.fields().filter{it.first in deliveryFields}){copy(c,it)}}
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun AccountScreen(
    accounts:Set<Channel>,states:Map<Channel,AccountState>,busy:Boolean,background:Boolean,
    updated:Long,compact:Boolean,groupStations:Boolean,onCompact:(Boolean)->Unit,onGroupStations:(Boolean)->Unit,
    onRefresh:(Channel?,Boolean)->Unit,onBack:()->Unit,onLogin:(Channel)->Unit,
    onBackground:(Boolean)->Unit,onLogout:(Channel)->Unit
){
    Scaffold(containerColor=MaterialTheme.colorScheme.background,topBar={TopAppBar(title={Text("账号管理")},navigationIcon={TextButton(onClick=onBack){Text("返回")}})}){padding->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)){
            Meta("连接快递平台，统一查看包裹。")
            val c=LocalContext.current.applicationContext
            for(ch in Channel.entries){
                val connected=ch in accounts
                val name=when(ch){Channel.TAOBAO->"淘宝 / 菜鸟";Channel.ZTO->"中通快递";Channel.YTO->"圆通速递"}
                val color=when(ch){Channel.TAOBAO->Color(0xFFF08028);Channel.ZTO->Color(0xFF347BC5);Channel.YTO->Color(0xFF8661C5)}
                val mark=when(ch){Channel.TAOBAO->"淘";Channel.ZTO->"中";Channel.YTO->"圆"}
                val phone=if(connected&&ch!=Channel.TAOBAO)CarrierCredentials.load(c,ch)?.phone.orEmpty() else ""
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            PlatformMark(mark,color)
                            Column(Modifier.weight(1f)){
                                Text(name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                Meta(if(ch==Channel.TAOBAO) "淘宝账号 · 菜鸟包裹" else "独立账号 · 收件 · 寄件")
                                if(phone.length==11)Meta(phone.take(3)+"****"+phone.takeLast(4))
                            }
                            val state=states[ch]?:AccountState.NOT_LOGGED_IN
                            Pill(state.label,when(state){AccountState.EXPIRED,AccountState.FAILED->MaterialTheme.colorScheme.error;AccountState.VERIFIED->Color(0xFF31804B);else->MaterialTheme.colorScheme.onSurfaceVariant})
                        }
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Button(onClick={onLogin(ch)},enabled=!busy,modifier=Modifier.weight(1f)){Text(if(connected) "重新登录" else "登录账号")}
                            if(connected)OutlinedButton(onClick={onLogout(ch)},enabled=!busy){Text("退出",color=MaterialTheme.colorScheme.error)}
                        }
                        if(connected&&states[ch]!=AccountState.EXPIRED){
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
                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    if(updated>0)Meta("最近同步："+java.text.SimpleDateFormat("MM月dd日 HH:mm",Locale.CHINA).format(java.util.Date(updated)))
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OutlinedButton(onClick={onRefresh(null,false)},enabled=!busy){Text("同步全部")}
                        OutlinedButton(onClick={onRefresh(null,true)},enabled=!busy){Text("完整同步")}
                    }
                }
            }
            Text("浏览偏好",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(16.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){Text("紧凑显示已签收包裹",Modifier.weight(1f));Switch(compact,onCompact)}
                    Row(verticalAlignment=Alignment.CenterVertically){Text("待取件按驿站分组",Modifier.weight(1f));Switch(groupStations,onGroupStations)}
                }
            }
            Text("隐私与安全",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Meta("淘宝 Cookie 保存在本机 WebView；中通、圆通 Token 使用 Android Keystore 加密保存。已保存凭据不代表会话有效。")
        }
    }
}

@Composable private fun PlatformMark(mark:String,color:Color){
    Box(Modifier.size(46.dp).background(color.copy(alpha=.14f),RoundedCornerShape(13.dp)),contentAlignment=Alignment.Center){
        Text(mark,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,color=color)
    }
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalFoundationApi::class)
@Composable private fun QueryScreen(history:List<ManualParcel>,onBack:()->Unit,onQuery:suspend(String)->Trace,onRemove:(String)->Unit){
    val c=LocalContext.current;val scope=rememberCoroutineScope()
    var no by remember{mutableStateOf("")};var trace by remember{mutableStateOf<Trace?>(null)}
    var error by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
    fun run(){
        val value=no.trim().uppercase(Locale.ROOT)
        if(value.isBlank()||busy)return
        if(!value.matches(Regex("[A-Z0-9-]{4,64}"))){error="请输入有效运单号";return}
        busy=true;error="";trace=null
        scope.launch{try{trace=onQuery(value)}catch(e:CancellationException){throw e}catch(e:Exception){error=message(e)}finally{busy=false}}
    }
    Scaffold(topBar={TopAppBar(title={Text("快递查询")},navigationIcon={TextButton(onClick=onBack){Text("返回")}})}){padding->
        LazyColumn(Modifier.padding(padding).fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            item{
                OutlinedTextField(no,{no=it},singleLine=true,label={Text("运单号")},modifier=Modifier.fillMaxWidth())
                Button(onClick={run()},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(busy) "查询中…" else "查询")}
            }
            if(error.isNotBlank())item{Text(error,color=MaterialTheme.colorScheme.error)}
            trace?.let{t->
                item{Text(t.company+" "+t.status,style=MaterialTheme.typography.titleMedium);if(t.nodes.isEmpty()) Meta("暂无轨迹")}
                if(t.nodes.isNotEmpty()) item{TraceTimeline(t.nodes){copy(c,it)}}
            }
            item{Text("查询历史",style=MaterialTheme.typography.titleMedium)}
            items(history,key={it.mailNo}){m->Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={no=m.mailNo;trace=m.trace;error=""},modifier=Modifier.weight(1f)){Text(m.mailNo)}
                TextButton(onClick={copy(c,m.mailNo)}){Text("复制")}
                TextButton(onClick={onRemove(m.mailNo)}){Text("删除")}
            }}
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable private fun FilterSheet(parcels:List<Parcel>,initial:Filters,onDismiss:()->Unit,onApply:(Filters)->Unit){
    var draft by remember{mutableStateOf(initial)}
    ModalBottomSheet(onDismissRequest=onDismiss){
        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp).navigationBarsPadding()){
            Text("筛选包裹",style=MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                FilterGroup.entries.forEach{group->
                    val options=(group.options(parcels)+draft[group].orEmpty()).distinct()
                    if(options.isNotEmpty()){
                        Text(group.label,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=12.dp))
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            options.forEach{option->
                                val active=option in draft[group].orEmpty()
                                FilterChip(active,onClick={
                                    val values=if(active) draft[group].orEmpty()-option else draft[group].orEmpty()+option
                                    draft=if(values.isEmpty()) draft-group else draft+(group to values)
                                },label={Text(option)})
                            }
                        }
                        if(group==FilterGroup.TRADE) Text("仅淘宝、天猫、闲鱼明确交易状态；物流签收不代表确认收货。",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Text("符合条件 "+parcels.count(draft::matches)+" 件",Modifier.padding(vertical=8.dp))
            Row(Modifier.fillMaxWidth().padding(bottom=16.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                OutlinedButton(onClick={draft=emptyMap()},modifier=Modifier.weight(1f)){Text("重置")}
                Button(onClick={onApply(draft)},modifier=Modifier.weight(1f)){Text("确定")}
            }
        }
    }
}
@Composable private fun LoginScreen(onCancel:()->Unit,onDone:()->Unit){
    var notice by remember{mutableStateOf("")}
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(onClick=onCancel){Text("取消")}
            Button(onClick=onDone){Text("登录完成")}
        }
        if(notice.isNotBlank()) Text(notice,style=MaterialTheme.typography.bodySmall)
        AndroidView(factory={c->WebView(c).apply{
            CookieManager.getInstance().setAcceptCookie(true)
            settings.javaScriptEnabled=true;settings.domStorageEnabled=true
            settings.allowFileAccess=false;settings.allowContentAccess=false
            settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                    if(!request.isForMainFrame)return false
                    val url=request.url;val host=url.host?.lowercase(Locale.ROOT).orEmpty()
                    val allowed=url.scheme=="https"&&(host=="taobao.com"||host.endsWith(".taobao.com"))
                    if(!allowed) notice="登录跳转至未验证域名，已阻止。"
                    return !allowed
                }
            }
            loadUrl(LOGIN_URL)
        }},modifier=Modifier.fillMaxWidth().weight(1f),onRelease={it.stopLoading();it.destroy()})
    }
}
