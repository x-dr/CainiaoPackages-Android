package io.github.xdr.cainiaopackages

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun phoneDigits(raw:String):String {
    var digits=raw.filter{it in '0'..'9'}
    if(digits.startsWith("0086")&&digits.length>11)digits=digits.drop(4)
    else if(digits.startsWith("86")&&digits.length>11)digits=digits.drop(2)
    return digits.take(11)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarrierLoginScreen(channel:Channel,onCancel:()->Unit,onDone:()->Unit){
    val context=LocalContext.current.applicationContext
    val client=remember(channel){if(channel==Channel.FC) null else CarrierClient(context,channel)}
    val locker=remember(channel){if(channel==Channel.FC) LockerClient(context) else null}
    val scope=rememberCoroutineScope()
    var phone by remember(channel){mutableStateOf(CarrierCredentials.load(context,channel)?.phone.orEmpty())}
    var password by remember(channel){mutableStateOf("")}
    var captcha by remember(channel){mutableStateOf<CarrierClient.Captcha?>(null)}
    var imageCode by remember(channel){mutableStateOf("")}
    var smsCode by remember(channel){mutableStateOf("")}
    var smsPhone by remember(channel){mutableStateOf("")}
    var busy by remember(channel){mutableStateOf(false)}
    var error by remember(channel){mutableStateOf("")}
    var website by remember(channel){mutableStateOf(false)}
    if (website && channel==Channel.ZTO) {
        BackHandler { website=false }
        WebAccountLogin(WebSite.ZTO,onCancel={website=false},onDone=onDone)
        return
    }
    var countdown by remember(channel){mutableIntStateOf(0)}
    fun failure(e:Exception)=when(e){is ApiFailure,is CarrierSessionRequired->e.message.orEmpty();else->"请求失败，请检查网络后重试"}
    suspend fun loadCaptcha(){
        captcha=null;imageCode=""
        try{captcha=checkNotNull(client).captcha()}
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=failure(e)}
    }
    LaunchedEffect(channel){if(channel==Channel.YTO){busy=true;try{loadCaptcha()}finally{busy=false}}}
    LaunchedEffect(countdown){if(countdown>0){delay(1000);countdown--}}
    BackHandler(busy){}
    Scaffold(topBar={TopAppBar(title={Text("登录"+channel.label)},navigationIcon={TextButton(onClick=onCancel,enabled=!busy){Text("取消")}})}){padding->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            Text("使用本人已授权的官方账号登录。",style=MaterialTheme.typography.bodyMedium)
            OutlinedTextField(phone,{phone=phoneDigits(it);smsCode="";smsPhone=""},label={Text("手机号")},
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
            if(channel==Channel.ZTO){
                OutlinedTextField(password,{password=it},label={Text("中通账号密码")},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation(),
                    enabled=!busy,modifier=Modifier.fillMaxWidth())
                Button(onClick={
                    busy=true;error=""
                    scope.launch{
                        try{
                            checkNotNull(client).passwordLogin(phone,password)
                            password=""
                            if (WebAccounts.id(context,channel)!=null) WebAccounts.logout(context,channel)
                            onDone()
                        }
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){error=failure(e)}
                        finally{busy=false}
                    }
                },enabled=!busy&&phone.length==11&&password.isNotBlank(),modifier=Modifier.fillMaxWidth()){Text(if(busy)"登录中…" else "登录中通")}
                HorizontalDivider()
                OutlinedButton(onClick={password="";website=true},enabled=!busy,modifier=Modifier.fillMaxWidth()){
                    Text("中通官网短信登录")
                }
                Meta("短信登录和滑块验证均在中通官网完成。")
            }else{
                if(channel==Channel.YTO){
                    val bitmap=remember(captcha){captcha?.bytes?.let{BitmapFactory.decodeByteArray(it,0,it.size)}?.asImageBitmap()}
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OutlinedTextField(imageCode,{imageCode=it.filterNot(Char::isWhitespace).take(4)},label={Text("图形验证码")},
                            singleLine=true,enabled=!busy,modifier=Modifier.weight(1f))
                        if(bitmap!=null)Image(bitmap,"图形验证码",Modifier.width(100.dp).height(48.dp))
                    }
                    TextButton(onClick={busy=true;error="";scope.launch{try{loadCaptcha()}finally{busy=false}}},enabled=!busy){Text("换一张验证码")}
                }
                OutlinedButton(onClick={
                    busy=true;error=""
                    scope.launch{
                        try{
                            if(locker!=null) locker.sendSms(phone)
                            else checkNotNull(client).sendSms(phone,imageCode,checkNotNull(captcha).key)
                            smsPhone=phone;countdown=60
                        }
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){error=failure(e);if(channel==Channel.YTO)loadCaptcha()}
                        finally{busy=false}
                    }
                },enabled=!busy&&countdown==0&&phone.length==11&&(locker!=null || (imageCode.length==4&&captcha!=null)),modifier=Modifier.fillMaxWidth()){
                    Text(if(countdown>0)"${countdown} 秒后重发" else "发送短信验证码")
                }
                if(smsPhone==phone&&smsPhone.isNotBlank())Text("短信已发送，请输入验证码。",style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(smsCode,{smsCode=it.filter{c->c in '0'..'9'}.take(8)},label={Text("短信验证码")},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),enabled=!busy,modifier=Modifier.fillMaxWidth())
                Button(onClick={
                    busy=true;error=""
                    scope.launch{
                        try{
                            if(locker!=null) locker.login(phone,smsCode) else checkNotNull(client).smsLogin(phone,smsCode)
                            smsCode="";onDone()
                        }
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){error=failure(e)}
                        finally{busy=false}
                    }
                },enabled=!busy&&phone.length==11&&smsPhone==phone&&smsCode.isNotBlank(),modifier=Modifier.fillMaxWidth()){Text(if(busy)"处理中…" else "登录"+channel.label)}
            }
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            Text("密码和验证码不会保存；登录 Token 使用 Android Keystore 加密存储。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
