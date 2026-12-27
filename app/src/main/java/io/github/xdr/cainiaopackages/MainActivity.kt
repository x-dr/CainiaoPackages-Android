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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private const val LOGIN_URL="https://h5.m.taobao.com/mlapp/olist.html"

class ParcelApplication : android.app.Application(), coil.ImageLoaderFactory {
    override fun newImageLoader() = coil.ImageLoader.Builder(this).okHttpClient(parcelHttp).build()
}

class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WebAccounts.cleanup(applicationContext)
        setContent {
            MaterialTheme(colorScheme=if(isSystemInDarkTheme()) darkColorScheme(
                primary=Color(0xFF2DC4BD), onPrimary=Color(0xFF003734), secondary=Color(0xFF34D399),
                primaryContainer=Color(0xFF0E2920), onPrimaryContainer=Color(0xFF75E6B4),
                tertiary=Color(0xFFA78BFA), background=Color(0xFF0B0F13), surface=Color(0xFF151B22),
                surfaceVariant=Color(0xFF1F2730)
            ) else lightColorScheme(
                primary=Color(0xFF0A7B77), secondary=Color(0xFF0B7A4B), tertiary=Color(0xFF6D42C7),
                primaryContainer=Color(0xFFECFDF5), onPrimaryContainer=Color(0xFF075738),
                background=Color(0xFFF3F6F8), surface=Color.White, surfaceVariant=Color(0xFFEBF0F4)
            )){
                Surface(Modifier.fillMaxSize()){ParcelApp()}
            }
        }
    }
}
internal fun copy(c:Context,value:String){
    if(value.isBlank()) return
    (c.getSystemService(ClipboardManager::class.java) ?: return).setPrimaryClip(ClipData.newPlainText("包裹信息",value))
    if(Build.VERSION.SDK_INT<33) Toast.makeText(c,"已复制",Toast.LENGTH_SHORT).show()
}
internal fun message(e:Exception)=when(e){is SessionRequired->e.message.orEmpty();is CarrierSessionRequired->e.message.orEmpty();is ApiFailure->e.message.orEmpty();else->"网络或本地数据异常，请稍后重试"}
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
    var initialQuery by remember{mutableStateOf<ManualParcel?>(null)}
    var queryOpen by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf<Parcel?>(null)}
    var copyParcel by remember{mutableStateOf<Parcel?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var tab by remember{mutableStateOf(Tab.ACTIVE)}
    var channel by remember{mutableStateOf<Channel?>(null)}
    val listState=rememberLazyListState()
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(pulling) { if(pulling) { delay(450); pulling=false } }
    var search by remember{mutableStateOf("")}
    var filters by remember{mutableStateOf<Filters>(emptyMap())}
    var showFilters by remember{mutableStateOf(false)}
    var accounts by remember{mutableStateOf<Map<Channel,String>>(emptyMap())}
    var states by remember{mutableStateOf<Map<Channel,AccountState>>(emptyMap())}
    val prefs=remember{c.getSharedPreferences("settings",Context.MODE_PRIVATE)}
    var compact by remember{mutableStateOf(prefs.getBoolean("compact",false))}
    var stationGrouping by remember{mutableStateOf(prefs.getBoolean("stationGrouping",false))}
    var choosing by remember{mutableStateOf(false)}
    var chosen by remember{mutableStateOf<List<String>>(emptyList())}
    var noteParcel by remember{mutableStateOf<Parcel?>(null)}
    var noteText by remember{mutableStateOf("")}
    var confirmArchive by remember{mutableStateOf(false)}
    LaunchedEffect(tab,channel,search,filters){listState.scrollToItem(0)}
    fun toggle(no:String){
        if(no.isBlank()) return
        val key=AccountPolicy.normalized(no)
        chosen=if(chosen.any{AccountPolicy.normalized(it)==key})chosen.filter{AccountPolicy.normalized(it)!=key}else AccountPolicy.numbers(chosen+no)
    }
    fun stopChoosing(){choosing=false;chosen=emptyList()}
    LaunchedEffect(accounts){
        stopChoosing();noteParcel=null;copyParcel=null;confirmArchive=false
        if(channel !in accounts) channel=null
    }
    val loggedIn=accounts.isNotEmpty()
    var background by remember{mutableStateOf(ParcelNotifications.enabled(c))}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ }
    suspend fun restore(){
        val (ids,checks,cache)=withContext(Dispatchers.IO){
            Triple(ParcelRepository.accounts(c),ParcelRepository.states(c),ParcelRepository.cached(c))
        }
        if(accounts!=ids){
            selected=null;initialQuery=null;filters=emptyMap();search="";showFilters=false
        }
        accounts=ids;states=checks;snapshot=cache
    }
    fun refresh(only:Channel?=null,full:Boolean=false,manual:Boolean=false){
        if(busy || (!manual && accounts.isEmpty())) return
        busy=true;error=""
        scope.launch{
            try{
                snapshot=if(manual) ParcelRepository.refreshManual(c)
                    else ParcelRepository.refresh(c,only,full){progress->
                        val checks=ParcelRepository.states(c)
                        withContext(Dispatchers.Main){snapshot=progress;states=checks}
                    }
                error=snapshot?.warnings.orEmpty().joinToString("\n")
            }
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=message(e);restore()}
            finally{
                states=withContext(Dispatchers.IO){ParcelRepository.states(c)}
                busy=false;pulling=false
            }
        }
    }
    fun loginFor(ch:Channel){ if(!busy) { if(ch==Channel.TAOBAO)login=true else carrierLogin=ch } }
    fun closeLogin(done:Channel?=null){
        login=false;carrierLogin=null
        scope.launch {
            restore()
            if(done!=null){
                filters=emptyMap();tab=Tab.ACTIVE;channel=null;search=""
                if(done in accounts) refresh(done) else error="未检测到登录状态，请在官方网页完成登录"
            }
        }
    }
    LaunchedEffect(Unit){restore();if(accounts.isNotEmpty())refresh()}
    val resuming=rememberUpdatedState(!busy && !login && carrierLogin==null && !queryOpen)
    DisposableEffect(activityContext){
        val owner=activityContext as? androidx.lifecycle.LifecycleOwner
        var paused=false
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_PAUSE) paused=true
            if(event==androidx.lifecycle.Lifecycle.Event.ON_RESUME && paused && resuming.value) {
                paused=false
                scope.launch { restore() }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose{owner?.lifecycle?.removeObserver(observer)}
    }
    BackHandler(login||carrierLogin!=null||queryOpen||selected!=null||account||choosing){
        when {
            login || carrierLogin!=null -> closeLogin()
            queryOpen -> {queryOpen=false;states=ParcelRepository.states(c)}
            selected!=null -> {selected=null;states=ParcelRepository.states(c)}
            account -> account=false
            choosing -> stopChoosing()
        }
    }
    carrierLogin?.let{ch->
        val site=WebSite.forChannel(ch)
        if(site!=null && ch!=Channel.ZTO) WebAccountLogin(site,onCancel={closeLogin()},onDone={closeLogin(ch)})
        else CarrierLoginScreen(ch,onCancel={closeLogin()},onDone={closeLogin(ch)})
        return
    }
    if(login){
        LoginScreen(onCancel={closeLogin()},onDone={
            CookieManager.getInstance().flush()
            SessionLedger.reset(c,Channel.TAOBAO)
            closeLogin(Channel.TAOBAO)
        })
        return
    }
    fun openQuery(item:ManualParcel?=null){initialQuery=item;queryOpen=true}
    fun removeManual(no:String){
        scope.launch{snapshot=ParcelRepository.update(c){it.copy(manual=it.manual.filter{m->m.mailNo!=no})}}
    }
    if(queryOpen){
        QueryScreen(initialQuery,snapshot?.recent.orEmpty(),onBack={queryOpen=false;states=ParcelRepository.states(c)},onQuery={no->
            val result=ParcelRepository.manual(c,no);snapshot=result.first;result.second
        },onClear={scope.launch{snapshot=ParcelRepository.update(c){it.copy(recent=emptyList())}}},
            onRemove={number->scope.launch{snapshot=ParcelRepository.update(c){it.copy(recent=it.recent-number)}}})
        return
    }
    selected?.let{p->DetailScreen(p,onBack={selected=null;states=ParcelRepository.states(c)});return}
    if(account){
        AccountScreen(
            accounts=accounts.keys, states=states, busy=busy, background=background,updated=snapshot?.updated?:0,
            lastSync=snapshot?.lastSync.orEmpty(),pending=snapshot?.pending.orEmpty(),
            compact=compact, groupStations=stationGrouping,
            onCompact={compact=it;prefs.edit().putBoolean("compact",it).apply()},
            onGroupStations={stationGrouping=it;prefs.edit().putBoolean("stationGrouping",it).apply()},
            onRefresh={channel,full->refresh(channel,full)},
            onBack={account=false},
            onLogin={loginFor(it)},
            onBackground={enabled->
                background=enabled;ParcelNotifications.setEnabled(c,enabled)
                if(enabled&&Build.VERSION.SDK_INT>=33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onLogout={confirmLogout=it}
        )
        confirmLogout?.let{ch->AlertDialog(
            onDismissRequest={confirmLogout=null},
            title={Text("退出"+ch.label+"登录？")},
            text={Text("将停止此渠道同步并清理其缓存。手动输入的运单号和最近查询会保留，其他渠道保持登录。")},
            dismissButton={TextButton(onClick={confirmLogout=null}){Text("取消")}},
            confirmButton={TextButton(onClick={
                confirmLogout = null
                busy = true
                scope.launch {
                    try {
                        ParcelRepository.logout(c,ch)
                        restore()
                        error = ""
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
    val view=remember(snapshot,search,filters,channel,stationGrouping) {
        ParcelList(snapshot,search,filters,channel,stationGrouping)
    }
    val groups=remember(view,tab){view.groups(tab)}
    val counts=remember(view,tab){view.channelCounts(tab)}
    val visibleNumbers=remember(view,tab,choosing) {
        if(!choosing) emptyList() else AccountPolicy.numbers(if(tab==Tab.MANUAL) view.manual.map{it.mailNo}
            else groups.flatMap{it.second}.map{it.mailNo})
    }
    val selectedKeys=remember(chosen){chosen.map(AccountPolicy::normalized).toSet()}
    val visibleKeys=remember(visibleNumbers){visibleNumbers.map(AccountPolicy::normalized).toSet()}
    val allSelected=visibleNumbers.isNotEmpty()&&visibleNumbers.all{AccountPolicy.normalized(it) in selectedKeys}
    val pickupCodes=if(choosing) AccountPolicy.codes(chosen,snapshot?.parcels.orEmpty()) else emptyList()
    val archivable=if(choosing) AccountPolicy.archived(chosen,snapshot?.parcels.orEmpty()) else emptySet()
    Scaffold(
        topBar={TopAppBar(title={Text(if(choosing)"已选 "+chosen.size else "我的快递",fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)},
            navigationIcon={if(!choosing) TextButton(onClick={account=true}){Text(if(states.values.any{it==AccountState.EXPIRED})"账号 !" else "账号")}},
            actions={
            if(choosing){
                TextButton(onClick={stopChoosing()}){Text("取消")}
                TextButton(onClick={
                    chosen=if(allSelected)chosen.filterNot{AccountPolicy.normalized(it) in visibleKeys} else AccountPolicy.numbers(chosen+visibleNumbers)
                },enabled=visibleNumbers.isNotEmpty()){Text(if(allSelected)"取消全选" else "全选")}
            }else{
                TextButton(onClick={choosing=true}){Text("多选")}
                TextButton(onClick={openQuery()}){Text("查件")}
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
            OutlinedTextField(search,{search=it},singleLine=true,label={Text(if(tab==Tab.MANUAL)"搜索手动运单" else "运单号、商品、驿站或备注")},
                modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),trailingIcon={
                    TextButton(onClick={showFilters=true},enabled=tab!=Tab.MANUAL){Text("筛选"+if(filters.isEmpty()) "" else " · "+filters.values.sumOf{it.size})}
                })
            ParcelTabs(view,tab,channel,counts,accounts.keys,states,
                onTab={tab=it},onChannel={channel=if(channel==it)null else it},onLogin={loginFor(it)})
            if(busy){
                LinearProgressIndicator(Modifier.fillMaxWidth())
                val pending=snapshot?.pending.orEmpty()
                Text(if(pending.isEmpty()) "正在更新…" else "正在同步 "+pending.joinToString("、"){it.label},
                    modifier=Modifier.padding(horizontal=16.dp,vertical=4.dp),style=MaterialTheme.typography.labelSmall,
                    color=MaterialTheme.colorScheme.primary,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if(filters.isNotEmpty()&&tab!=Tab.MANUAL) Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                Text("已筛选 "+view.count(Tab.ALL)+" 件",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={filters=emptyMap()}){Text("清除筛选")}
            }
            if(error.isNotBlank()) Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                Text(error,Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                if(loggedIn) TextButton(onClick={refresh(manual=tab==Tab.MANUAL)},enabled=!busy){Text("重试")}
                TextButton(onClick={error=""}){Text("关闭")}
            }
            PullToRefreshBox(isRefreshing=pulling,onRefresh={
                if(!busy && (loggedIn || tab==Tab.MANUAL)){
                    pulling=true
                    refresh(manual=tab==Tab.MANUAL)
                }
            },modifier=Modifier.weight(1f)){
                LazyColumn(Modifier.fillMaxSize(),state=listState,contentPadding=PaddingValues(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(tab==Tab.READY && !choosing) item(key="pickup-apps"){OfficialPickupApps()}
                    if(loggedIn && (tab==Tab.ACTIVE || tab==Tab.ALL) && filters.isEmpty() && search.isBlank())
                        item(key="overview"){ParcelOverview(view){tab=it}}
                    if(!loggedIn && tab!=Tab.MANUAL) item{
                        Card(Modifier.fillMaxWidth()){
                            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                                Text("连接账号，查看包裹",style=MaterialTheme.typography.titleMedium)
                                Meta("按需添加电商或快递账号，在这里查看物流和取件码。")
                                Button(onClick={account=true}){Text("去连接账号")}
                            }
                        }
                    }
                    if(tab==Tab.MANUAL){
                        item{Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            OutlinedButton(onClick={openQuery()},modifier=Modifier.weight(1f)){Text("添加手动查件")}
                            if(view.manual.isNotEmpty())TextButton(enabled=!busy,onClick={refresh(manual=true)}){Text("刷新记录")}
                        }}
                        items(view.manual,key={"manual:"+it.mailNo},contentType={"manual"}){m->
                            Card(onClick={if(choosing)toggle(m.mailNo) else openQuery(m)},modifier=Modifier.fillMaxWidth()){
                                Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                                    if(choosing) Checkbox(AccountPolicy.normalized(m.mailNo) in selectedKeys,{toggle(m.mailNo)})
                                    Column(Modifier.weight(1f)){
                                        Text(m.mailNo,fontFamily=FontFamily.Monospace)
                                        Meta(m.trace.company+" "+m.trace.status)
                                        Text(m.trace.nodes.firstOrNull()?.text ?: "刷新后查看当前轨迹",maxLines=2,overflow=TextOverflow.Ellipsis)
                                    }
                                    if(!choosing) Box {
                                        var open by remember{mutableStateOf(false)}
                                        TextButton(onClick={open=true}){Text("更多")}
                                        DropdownMenu(expanded=open,onDismissRequest={open=false}){
                                            val fields=listOf("运单号" to m.mailNo,"快递公司" to m.trace.company,
                                                "物流信息" to m.trace.nodes.firstOrNull()?.text.orEmpty())
                                            for((name,value) in fields) if(value.isNotBlank())
                                                DropdownMenuItem(text={Text("复制"+name)},onClick={open=false;copy(c,value)})
                                            DropdownMenuItem(text={Text("多选运单号")},onClick={open=false;choosing=true;toggle(m.mailNo)})
                                            DropdownMenuItem(text={Text("删除记录")},onClick={open=false;removeManual(m.mailNo)})
                                        }
                                    }
                                }
                            }
                        }
                    }else{
                        if(groups.isEmpty() && loggedIn && !busy) item{Text("暂无匹配包裹，下拉刷新试试",Modifier.padding(16.dp))}
                        for((label,ps) in groups){
                            if(label.isNotEmpty())item{Text(label+"（"+ps.size+"）",Modifier.padding(start=4.dp),fontWeight=FontWeight.SemiBold)}
                            items(ps,key={it.id},contentType={if(compact && it.signed) "compact" else "parcel"}){p->
                                ParcelCard(p,{if(choosing)toggle(p.mailNo) else selected=p},{if(choosing)toggle(p.mailNo) else copyParcel=p},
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
    if(showFilters) FilterSheet(view.options,filters,{showFilters=false},{filters=it;tab=Tab.ALL;showFilters=false})
    copyParcel?.let{p->AlertDialog(onDismissRequest={copyParcel=null},title={Text("复制包裹信息")},text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){
            if(p.mailNo.isNotBlank()) TextButton(onClick={choosing=true;chosen=AccountPolicy.numbers(chosen+p.mailNo);copyParcel=null}){Text("多选运单号")}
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
