package io.github.xdr.cainiaopackages

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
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
import androidx.compose.foundation.ExperimentalFoundationApi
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
            MaterialTheme(colorScheme=if(isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()){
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
private fun message(e:Exception)=when(e){is SessionRequired->e.message.orEmpty();is ApiFailure->e.message.orEmpty();else->"网络或本地数据异常，请稍后重试"}
private enum class Tab(val label:String){ALL("全部"),READY("待取"),TRANSIT("运输"),SIGNED("签收"),FRIEND("亲友"),MANUAL("手动")}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParcelApp(){
    val activityContext=LocalContext.current
    val c=activityContext.applicationContext
    val scope=rememberCoroutineScope()
    var snapshot by remember{mutableStateOf<Snapshot?>(null)}
    var login by remember{mutableStateOf(false)}
    var account by remember{mutableStateOf(false)}
    var widgetDialog by remember{mutableStateOf(false)}
    var queryOpen by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf<Parcel?>(null)}
    var copyParcel by remember{mutableStateOf<Parcel?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var tab by remember{mutableStateOf(Tab.ALL)}
    var search by remember{mutableStateOf("")}
    var filters by remember{mutableStateOf<Filters>(emptyMap())}
    var showFilters by remember{mutableStateOf(false)}
    var loggedIn by remember{mutableStateOf(MtopClient.accountKey()!=null)}
    var background by remember{mutableStateOf(ParcelNotifications.enabled(c))}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ }
    fun refresh(){
        if(busy) return
        busy=true;error=""
        scope.launch{
            try{snapshot=ParcelRepository.refresh(c);loggedIn=true}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=message(e);if(e is SessionRequired){loggedIn=false;snapshot=null}}
            finally{busy=false}
        }
    }
    LaunchedEffect(Unit){snapshot=ParcelRepository.cached(c);ParcelWidget.updateAll(c);if(loggedIn) refresh()}
    BackHandler(login||queryOpen||selected!=null){when{login->login=false;queryOpen->queryOpen=false;else->selected=null}}
    if(login){
        LoginScreen(onCancel={login=false},onDone={
            CookieManager.getInstance().flush()
            loggedIn=MtopClient.accountKey()!=null
            snapshot=ParcelRepository.cached(c)
            ParcelWidget.updateAll(c)
            filters=emptyMap();tab=Tab.ALL;login=false
            if(loggedIn) refresh() else error="未检测到登录状态，请在官方网页完成登录"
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
    val all=snapshot?.parcels.orEmpty().filter{!it.signed||it.mailNo !in snapshot?.archived.orEmpty()}
    val searched=all.filter{p->search.isBlank()||p.searchable.any{it.contains(search.trim(),true)}}
    val filtered=searched.filter(filters::matches)
    fun forTab(t:Tab):List<Parcel> = when(t){
        Tab.ALL->filtered.sortedWith(compareBy<Parcel>{if(it.arrived) 0 else if(!it.signed) 1 else 2}.thenByDescending{it.updated})
        Tab.READY->filtered.filter{it.arrived}.sortedByDescending{it.updated}
        Tab.TRANSIT->filtered.filter{!it.arrived&&!it.signed}.sortedByDescending{it.updated}
        Tab.SIGNED->filtered.filter{it.signed}.sortedByDescending{it.signedAt}
        Tab.FRIEND->filtered.filter{it.friend}.sortedByDescending{it.updated}
        Tab.MANUAL->emptyList()
    }
    Scaffold(
        topBar={TopAppBar(title={Text("我的包裹",fontWeight=FontWeight.Bold)},actions={
            TextButton(onClick={account=true},enabled=!busy){Text("账号")}
            TextButton(onClick={queryOpen=true}){Text("查件")}
            TextButton(onClick={refresh()},enabled=!busy){Text("刷新")}
        })}
    ){padding->
        Column(Modifier.fillMaxSize().padding(padding)){
            OutlinedTextField(search,{search=it},singleLine=true,label={Text("运单号 / 商品 / 店铺 / 收件人")},
                modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),trailingIcon={
                    TextButton(onClick={showFilters=true},enabled=tab!=Tab.MANUAL){Text("筛选"+if(filters.isEmpty()) "" else " · "+filters.values.sumOf{it.size})}
                })
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Tab.entries.forEach{t->FilterChip(selected=t==tab,onClick={tab=t},label={Text(t.label+" "+if(t==Tab.MANUAL) snapshot?.manual.orEmpty().size else forTab(t).size)})}
            }
            if(filters.isNotEmpty()&&tab!=Tab.MANUAL) Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                Text("已筛选 "+filtered.size+" 件",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={filters=emptyMap()}){Text("清除筛选")}
            }
            if(error.isNotBlank()) Text(error,Modifier.padding(horizontal=16.dp,vertical=4.dp),color=MaterialTheme.colorScheme.error)
            if(!loggedIn) Button(onClick={login=true},modifier=Modifier.padding(16.dp),enabled=!busy){Text("登录淘宝账号")}
            PullToRefreshBox(isRefreshing=busy,onRefresh={refresh()},modifier=Modifier.weight(1f)){
                LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(tab==Tab.MANUAL){
                        item{OutlinedButton(onClick={queryOpen=true},modifier=Modifier.fillMaxWidth()){Text("添加手动查件")}}
                        items(snapshot?.manual.orEmpty(),key={it.mailNo}){m->
                            Card(onClick={queryOpen=true},modifier=Modifier.fillMaxWidth()){
                                Column(Modifier.padding(14.dp)){Text(m.mailNo,fontFamily=FontFamily.Monospace);Text(m.trace.company+" "+m.trace.status);Text(m.trace.nodes.firstOrNull()?.text.orEmpty(),maxLines=2)}
                            }
                        }
                    }else{
                        val visible=forTab(tab)
                        if(visible.isEmpty()&&!busy) item{Text(if(loggedIn) "暂无匹配包裹，下拉刷新试试" else "登录后同步你的包裹",Modifier.padding(16.dp))}
                        if(tab==Tab.ALL){
                            val groups=listOf("待取件" to visible.filter{it.arrived},"运输中" to visible.filter{!it.signed&&!it.arrived},"已签收" to visible.filter{it.signed})
                            for((label,ps) in groups) if(ps.isNotEmpty()){
                                item{Text(label+"（"+ps.size+"）",Modifier.padding(start=4.dp),fontWeight=FontWeight.SemiBold)}
                                items(ps,key={it.mailNo}){p->ParcelCard(p,{selected=p},{copyParcel=p})}
                            }
                        }else items(visible,key={it.mailNo}){p->ParcelCard(p,{selected=p},{copyParcel=p})}
                        if(tab==Tab.SIGNED&&snapshot?.archived.orEmpty().isNotEmpty()) item{
                            OutlinedButton(onClick={scope.launch{snapshot=ParcelRepository.update(c){it.copy(archived=emptySet())}}}){Text("恢复归档")}
                        }
                    }
                }
            }
        }
    }
    if(showFilters) FilterSheet(searched,filters,{showFilters=false},{filters=it;tab=Tab.ALL;showFilters=false})
    if(account) AlertDialog(onDismissRequest={account=false},title={Text("账号与设置")},text={
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text(if(loggedIn) "检测到候选登录状态" else "未登录")
            Button(onClick={account=false;login=true},enabled=!busy){Text("登录 / 切换账号")}
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("后台刷新与到站通知",Modifier.weight(1f))
                Switch(background,onCheckedChange={
                    background=it;ParcelNotifications.setEnabled(c,it)
                    if(it&&Build.VERSION.SDK_INT>=33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                })
            }
            Text("系统调度约每 30 分钟，不能保证准时。",style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={account=false;widgetDialog=true},modifier=Modifier.fillMaxWidth()){Text("添加桌面小组件")}
            if(loggedIn) OutlinedButton(onClick={
                account=false;busy=true
                scope.launch{
                    try{ParcelNotifications.setEnabled(c,false);background=false;ParcelRepository.logout(c);snapshot=null;filters=emptyMap();loggedIn=false;error=""}
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){error=message(e)}
                    finally{busy=false}
                }
            },enabled=!busy){Text("退出并清理缓存")}
        }
    },confirmButton={TextButton(onClick={account=false}){Text("完成")}})
    if(widgetDialog) WidgetSetupDialog(activityContext,onDismiss={widgetDialog=false})
    copyParcel?.let{p->AlertDialog(onDismissRequest={copyParcel=null},title={Text("复制包裹信息")},text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){
            p.fields().forEach{(label,value)->TextButton(onClick={copy(c,value);copyParcel=null}){Text("复制"+label)}}
            TextButton(onClick={copy(c,p.fields().joinToString("\n"){it.first+"："+it.second});copyParcel=null}){Text("复制包裹摘要")}
            if(p.signed) TextButton(onClick={scope.launch{snapshot=ParcelRepository.update(c){it.copy(archived=it.archived+p.mailNo)}};copyParcel=null}){Text("归档隐藏")}
        }
    },confirmButton={TextButton(onClick={copyParcel=null}){Text("关闭")}})}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun ParcelCard(p:Parcel,onClick:()->Unit,onLong:()->Unit){
    Card(Modifier.fillMaxWidth().combinedClickable(onClick=onClick,onLongClick=onLong)){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(p.label,color=if(p.arrived) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                if(p.friend) Text("亲友件  ",style=MaterialTheme.typography.labelMedium)
                Text(p.sourceName,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                if(p.image.isNotBlank()) AsyncImage(p.image,contentDescription=null,modifier=Modifier.size(54.dp))
                Column(Modifier.weight(1f)){
                    Text(p.title.ifBlank{p.company.ifBlank{"快递"}+"包裹"},fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(p.shop.isNotBlank()) Text("店铺 · "+p.shop,style=MaterialTheme.typography.bodySmall)
                }
            }
            Text(p.company,style=MaterialTheme.typography.labelMedium)
            Text(p.mailNo,fontFamily=FontFamily.Monospace)
            if(p.recipient.isNotBlank()) Text(p.recipient,style=MaterialTheme.typography.bodySmall)
            if(p.station.isNotBlank()) Text(p.station,style=MaterialTheme.typography.bodySmall)
            if(p.route.isNotBlank()) Text(p.route,style=MaterialTheme.typography.bodySmall)
            if(p.signedAt.isNotBlank()&&p.signed) Text("签收 · "+p.signedAt,style=MaterialTheme.typography.bodySmall)
            else if(p.updated.isNotBlank()) Text("更新 · "+p.updated,style=MaterialTheme.typography.bodySmall)
            if(!p.signed&&p.pickup.isNotBlank()) Text("取件码  "+p.pickup,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleLarge)
            else if(!p.signed&&p.codeHidden) Text("取件码见短信 / 菜鸟 App")
            if(p.latest.isNotBlank()&&!p.signed) Text(p.latest,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
        }
    }
}
@OptIn(ExperimentalFoundationApi::class,ExperimentalMaterial3Api::class)
@Composable private fun DetailScreen(p:Parcel,onBack:()->Unit){
    val c=LocalContext.current
    var trace by remember(p.mailNo){mutableStateOf<Trace?>(null)}
    var error by remember{mutableStateOf("")}
    var loading by remember{mutableStateOf(true)}
    LaunchedEffect(p.mailNo){try{trace=MtopClient.trace(p.mailNo)}catch(e:CancellationException){throw e}catch(e:Exception){error=message(e)}finally{loading=false}}
    Scaffold(topBar={TopAppBar(title={Text("包裹详情")},navigationIcon={TextButton(onClick=onBack){Text("返回")}})}){padding->
        LazyColumn(Modifier.padding(padding).fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            items(p.fields()){(key,value)->
                Column(Modifier.fillMaxWidth().combinedClickable(onClick={},onLongClick={copy(c,value)})){
                    Text(key,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value,style=MaterialTheme.typography.bodyLarge)
                    HorizontalDivider(Modifier.padding(top=10.dp))
                }
            }
            item{Text("物流轨迹",style=MaterialTheme.typography.titleMedium)}
            if(loading) item{CircularProgressIndicator()}
            if(error.isNotBlank()) item{Text(error,color=MaterialTheme.colorScheme.error)}
            if(!loading&&error.isBlank()&&trace?.nodes.orEmpty().isEmpty()) item{Text("暂无物流轨迹")}
            items(trace?.nodes.orEmpty()){node->
                Column(Modifier.fillMaxWidth().combinedClickable(onClick={},onLongClick={copy(c,node.time+"\n"+node.text)})){
                    Text(node.time,style=MaterialTheme.typography.labelMedium);Text(node.text)
                }
            }
        }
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
            trace?.let{t->item{Text(t.company+" "+t.status);if(t.nodes.isEmpty()) Text("暂无轨迹")};items(t.nodes){node->Column(Modifier.combinedClickable(onClick={},onLongClick={copy(c,node.time+"\n"+node.text)})){Text(node.time);Text(node.text)}}}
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

@Composable
private fun WidgetSetupDialog(c:Context,onDismiss:()->Unit){
    val manager=remember(c){AppWidgetManager.getInstance(c)}
    val component=remember(c){ComponentName(c,ParcelWidget::class.java)}
    val registered=runCatching{manager.installedProviders.any{it.provider==component}}.getOrDefault(false)
    val count=runCatching{manager.getAppWidgetIds(component).size}.getOrDefault(0)
    val pin=runCatching{manager.isRequestPinAppWidgetSupported}.getOrDefault(false)
    var feedback by remember{mutableStateOf("")}
    AlertDialog(onDismissRequest=onDismiss,title={Text("添加桌面小组件")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(if(registered) "系统已识别待取快递小组件" else "系统当前未报告此小组件，请尝试更新 App 或重启桌面。")
            Text("已添加："+count+" 个")
            Text("也可长按桌面空白处 → 小组件 → 我的包裹 / 待取快递。",style=MaterialTheme.typography.bodySmall)
            if(!pin) Text("当前桌面不支持 App 内直接添加，请使用桌面小组件选择器。",style=MaterialTheme.typography.bodySmall)
            if(feedback.isNotBlank()) Text(feedback,style=MaterialTheme.typography.bodySmall)
        }
    },confirmButton={
        if(pin&&registered) Button(onClick={
            val accepted=runCatching{manager.requestPinAppWidget(component,null,null)}.getOrDefault(false)
            feedback=if(accepted) "请求已提交，请在系统弹窗确认添加。" else "无法直接添加，请通过桌面选择器操作。"
        }){Text("添加到桌面")}
        else TextButton(onClick=onDismiss){Text("知道了")}
    },dismissButton={if(pin&&registered) TextButton(onClick=onDismiss){Text("关闭")}})
}
