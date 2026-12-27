package io.github.xdr.cainiaopackages

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun phoneDigits(raw: String): String {
    var digits = raw.filter { it in '0'..'9' }
    if (digits.startsWith("0086") && digits.length > 11) digits = digits.drop(4)
    else if (digits.startsWith("86") && digits.length > 11) digits = digits.drop(2)
    return digits.take(11)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarrierLoginScreen(channel: Channel, onCancel: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val colors = LocalParcelColors.current
    val client = remember(channel) { if (channel == Channel.FC) null else CarrierClient(context, channel) }
    val locker = remember(channel) { if (channel == Channel.FC) LockerClient(context) else null }
    val scope = rememberCoroutineScope()
    var phone by remember(channel) { mutableStateOf(phoneDigits(CarrierCredentials.load(context, channel)?.phone.orEmpty())) }
    var phoneEdited by remember(channel) { mutableStateOf(false) }
    var password by remember(channel) { mutableStateOf("") }
    var captcha by remember(channel) { mutableStateOf<CarrierClient.Captcha?>(null) }
    var imageCode by remember(channel) { mutableStateOf("") }
    var smsCode by remember(channel) { mutableStateOf("") }
    var smsPhone by remember(channel) { mutableStateOf("") }
    var busy by remember(channel) { mutableStateOf(false) }
    var error by remember(channel) { mutableStateOf("") }
    var website by remember(channel) { mutableStateOf(false) }

    if (website && channel == Channel.ZTO) {
        BackHandler { website = false }
        // Only attach phone to ZTO website token if the user explicitly typed an 11-digit phone in this form.
        val boundPhone = if (phoneEdited && phone.length == 11) phone else ""
        WebAccountLogin(WebSite.ZTO, onCancel = { website = false }, onDone = onDone, ztoPhone = boundPhone)
        return
    }

    var countdown by remember(channel) { mutableIntStateOf(0) }
    fun failure(e: Exception) = when (e) {
        is ApiFailure, is CarrierSessionRequired -> e.message.orEmpty()
        else -> "请求失败，请检查网络后重试"
    }

    suspend fun loadCaptcha(preserveError: Boolean = false) {
        captcha = null
        imageCode = ""
        try {
            val fetched = checkNotNull(client).captcha()
            captcha = fetched
            val decoded = BitmapFactory.decodeByteArray(fetched.bytes, 0, fetched.bytes.size)
            if (decoded == null) {
                error = "图形码图片无法显示，请换一张"
            } else if (!preserveError) {
                error = ""
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!preserveError) error = failure(e)
        }
    }

    LaunchedEffect(channel) {
        if (channel == Channel.YTO) {
            busy = true
            try { loadCaptcha() } finally { busy = false }
        }
    }
    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown--
        }
    }
    BackHandler(busy) {}

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = { Text("登录" + channel.label, fontWeight = FontWeight.SemiBold) },
                navigationIcon = { TextButton(onClick = onCancel, enabled = !busy) { Text("取消") } }
            )
        }
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.card),
                border = BorderStroke(0.75.dp, colors.cardBorder)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        when (channel) {
                            Channel.ZTO -> "密码登录（免滑块，推荐）"
                            Channel.YTO -> "圆通短信登录"
                            Channel.FC -> "丰巢短信登录"
                            else -> "官方账号登录"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (channel == Channel.FC) {
                        Meta("仅用于接收丰巢登录短信验证码，凭据保存在本机 Android Keystore。若丰巢要求滑块验证，请稍后再试。")
                    }
                    OutlinedTextField(
                        value = phone,
                        onValueChange = {
                            phone = phoneDigits(it)
                            phoneEdited = true
                            smsCode = ""
                            smsPhone = ""
                        },
                        label = { Text("11 位手机号") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (channel == Channel.ZTO) {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("中通账号密码") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            visualTransformation = PasswordVisualTransformation(),
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (error.isNotBlank()) AuthErrorBanner(error)
                        Button(
                            onClick = {
                                busy = true; error = ""
                                scope.launch {
                                    try {
                                        checkNotNull(client).passwordLogin(phone, password)
                                        password = ""
                                        if (WebAccounts.id(context, channel) != null) WebAccounts.logout(context, channel)
                                        onDone()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = failure(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && phone.length == 11 && password.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.brandButton, contentColor = Color.White)
                        ) { Text(if (busy) "登录中…" else "登录中通", Modifier.padding(vertical = 4.dp)) }
                    } else {
                        if (channel == Channel.YTO) {
                            val bitmap = remember(captcha) {
                                captcha?.bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = imageCode,
                                    onValueChange = { imageCode = it.filterNot(Char::isWhitespace).take(4) },
                                    label = { Text("4 位图形码") },
                                    singleLine = true,
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color.White,
                                    border = BorderStroke(0.75.dp, colors.cardBorder),
                                    modifier = Modifier
                                        .width(108.dp)
                                        .height(52.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !busy, role = Role.Button, onClickLabel = "换一张图形验证码") {
                                            busy = true; error = ""
                                            scope.launch { try { loadCaptcha() } finally { busy = false } }
                                        }
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        if (bitmap != null) {
                                            Image(bitmap, "图形验证码，点按换一张", Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
                                        } else {
                                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                        }
                                    }
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = smsCode,
                                onValueChange = { smsCode = it.filter { c -> c in '0'..'9' }.take(8) },
                                label = { Text("短信验证码") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                enabled = !busy,
                                modifier = Modifier.weight(1f)
                            )
                            FilledTonalButton(
                                onClick = {
                                    busy = true; error = ""
                                    scope.launch {
                                        try {
                                            if (locker != null) locker.sendSms(phone)
                                            else checkNotNull(client).sendSms(phone, imageCode, checkNotNull(captcha).key)
                                            smsPhone = phone
                                            countdown = 60
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            error = if (channel == Channel.YTO) "发送短信失败：" + failure(e) else failure(e)
                                            if (channel == Channel.YTO) loadCaptcha(preserveError = true)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && countdown == 0 && phone.length == 11 &&
                                    (locker != null || (imageCode.length == 4 && captcha != null)),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
                            ) {
                                Text(
                                    if (countdown > 0) "${countdown}s"
                                    else if (smsPhone == phone && smsPhone.isNotBlank()) "重新发送"
                                    else "获取验证码",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        if (channel == Channel.YTO) {
                            when {
                                phone.length != 11 -> Meta("手机号还差 ${11 - phone.length} 位")
                                imageCode.length != 4 -> Meta("图形码还差 ${4 - imageCode.length} 位，点右侧图片可换一张")
                            }
                        }

                        if (smsPhone == phone && smsPhone.isNotBlank()) {
                            Text(
                                "✓ 短信已发送，请查收后输入验证码登录。",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = colors.statusReady
                            )
                        }

                        if (error.isNotBlank()) AuthErrorBanner(error)

                        Button(
                            onClick = {
                                busy = true; error = ""
                                scope.launch {
                                    try {
                                        if (locker != null) locker.login(phone, smsCode)
                                        else checkNotNull(client).smsLogin(phone, smsCode)
                                        smsCode = ""
                                        onDone()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = failure(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && phone.length == 11 && smsPhone == phone && smsCode.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.brandButton, contentColor = Color.White)
                        ) { Text(if (busy) "处理中…" else "登录" + channel.label, Modifier.padding(vertical = 4.dp)) }
                    }
                }
            }

            if (channel == Channel.ZTO) {
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    border = BorderStroke(0.75.dp, colors.cardBorder)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("官网短信登录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Meta("中通发短信前需要完成滑块验证，请在官网页面登录成功（能看到「我的快递」）后点击右上角「登录完成」。")
                        FilledTonalButton(
                            onClick = { password = ""; website = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("打开中通官网登录", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }

            Meta("密码和验证码不会保存；登录 Token 使用 Android Keystore 加密存储。")
        }
    }
}

@Composable
private fun AuthErrorBanner(message: String) {
    val colors = LocalParcelColors.current
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.statusDangerSurface
    ) {
        Text(
            message,
            Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = colors.statusDanger
        )
    }
}
