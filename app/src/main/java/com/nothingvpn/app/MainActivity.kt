package com.nothingvpn.app

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.nothingvpn.app.ui.*
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

data class VpnStatus(
    val running: Boolean = false,
    val mode: String = NothingVpnService.MODE_DNS,
    val dns: String = NothingVpnService.DNS_NAME,
    val error: String? = null,
    val since: Long = 0L,
    val bytesIn: Long = 0L,
    val bytesOut: Long = 0L,
    val stamp: Long = 0L
) {
    companion object {
        fun fromIntent(intent: Intent): VpnStatus = VpnStatus(
            running = intent.getBooleanExtra("running", false),
            mode = intent.getStringExtra("mode") ?: NothingVpnService.MODE_DNS,
            dns = intent.getStringExtra("dns") ?: NothingVpnService.DNS_NAME,
            error = intent.getStringExtra("error"),
            since = intent.getLongExtra("since", 0L),
            bytesIn = intent.getLongExtra("bytesIn", 0L),
            bytesOut = intent.getLongExtra("bytesOut", 0L),
            stamp = intent.getLongExtra("stamp", 0L)
        )

        fun fromPrefs(context: Context): VpnStatus {
            val p = context.getSharedPreferences("vpn_status", Context.MODE_PRIVATE)
            return VpnStatus(
                running = p.getBoolean("running", false),
                mode = p.getString("mode", NothingVpnService.MODE_DNS) ?: NothingVpnService.MODE_DNS,
                dns = p.getString("dns", NothingVpnService.DNS_NAME) ?: NothingVpnService.DNS_NAME,
                error = p.getString("error", null),
                since = p.getLong("since", 0L),
                bytesIn = p.getLong("bytesIn", 0L),
                bytesOut = p.getLong("bytesOut", 0L),
                stamp = p.getLong("stamp", 0L)
            )
        }
    }
}

class MainActivity : ComponentActivity() {

    private lateinit var statusState: MutableState<VpnStatus>

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == NothingVpnService.ACTION_STATUS) {
                statusState.value = VpnStatus.fromIntent(intent)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            statusReceiver,
            IntentFilter(NothingVpnService.ACTION_STATUS),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // Ask the :native process for its real state (no response means VPN is off)
        sendBroadcast(Intent(NothingVpnService.ACTION_PING).setPackage(packageName))
    }

    override fun onStop() {
        try { unregisterReceiver(statusReceiver) } catch (_: Throwable) {}
        super.onStop()
    }

    private var pendingConnect: (() -> Unit)? = null

    private val vpnPrepareLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingConnect?.invoke()
        }
        pendingConnect = null
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* proceed regardless */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        statusState = mutableStateOf(VpnStatus.fromPrefs(this))
        requestNotifIfNeeded()
        setContent {
            NothingVpnTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = NothingBlack) {
                    VpnScreen(
                        status = statusState,
                        onConnectRequest = { mode -> startVpnWithPermission(mode) },
                        onDisconnectRequest = { stopVpn() }
                    )
                }
            }
        }
    }

    private fun requestNotifIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun startVpnWithPermission(mode: String) {
        val prepareIntent = VpnService.prepare(this)
        val connectAction = {
            val intent = Intent(this, NothingVpnService::class.java).apply {
                action = NothingVpnService.ACTION_CONNECT
                putExtra(NothingVpnService.EXTRA_MODE, mode)
                putExtra(NothingVpnService.EXTRA_DNS_HOST, DnsProviders.default.host)
                putExtra(NothingVpnService.EXTRA_DNS_NAME, DnsProviders.default.name)
            }
            ContextCompat.startForegroundService(this, intent)
        }
        if (prepareIntent != null) {
            pendingConnect = connectAction
            vpnPrepareLauncher.launch(prepareIntent)
        } else {
            connectAction()
        }
    }

    private fun stopVpn() {
        val intent = Intent(this, NothingVpnService::class.java).apply {
            action = NothingVpnService.ACTION_DISCONNECT
        }
        startService(intent)
    }
}

@Composable
fun VpnScreen(
    status: State<VpnStatus>,
    onConnectRequest: (String) -> Unit,
    onDisconnectRequest: () -> Unit
) {
    val dns = DnsProviders.default
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nothing_vpn", Context.MODE_PRIVATE) }
    var mode by remember {
        mutableStateOf(prefs.getString("vpn_mode", NothingVpnService.MODE_YOUTUBE)
            ?: NothingVpnService.MODE_YOUTUBE)
    }

    val st by status
    var lastStamp by remember { mutableLongStateOf(st.stamp) }
    var stale by remember { mutableStateOf(false) }

    LaunchedEffect(st.stamp) {
        if (st.stamp != 0L) {
            lastStamp = st.stamp
            stale = false
        }
    }

    // Heartbeat from :native every second; if it stops, VPN died
    LaunchedEffect(Unit) {
        while (true) {
            val cur = status.value
            if (cur.running && lastStamp != 0L &&
                System.currentTimeMillis() - lastStamp > 3500L
            ) {
                stale = true
            }
            delay(1000)
        }
    }

    val isRunning = st.running && !stale
    val elapsed = if (isRunning && st.since > 0) System.currentTimeMillis() - st.since else 0L
    val errorText = st.error ?: if (stale) "Соединение прервано" else null

    val accent by animateColorAsState(
        targetValue = if (isRunning) NothingRed else NothingGray,
        animationSpec = tween(400),
        label = "accent"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NothingBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Header()

        Spacer(modifier = Modifier.height(28.dp))

        StatusBlock(isRunning = isRunning, accent = accent, activeName = st.dns, activeMode = st.mode)

        if (!isRunning && errorText != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = errorText,
                color = NothingRed,
                fontSize = 11.sp,
                fontFamily = NothingFont,
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(28.dp))

        PowerButton(
            isRunning = isRunning,
            accent = accent,
            onClick = {
                if (isRunning) onDisconnectRequest() else onConnectRequest(mode)
            }
        )

        Spacer(modifier = Modifier.height(24.dp))

        TimerAndStats(isRunning = isRunning, elapsed = elapsed, bytesIn = st.bytesIn, bytesOut = st.bytesOut)

        Spacer(modifier = Modifier.height(36.dp))

        ModeSelector(
            selectedMode = mode,
            enabled = !isRunning,
            onSelect = {
                mode = it
                prefs.edit().putString("vpn_mode", it).apply()
            }
        )

        if (mode == NothingVpnService.MODE_DNS) {
            Spacer(modifier = Modifier.height(28.dp))
            DnsCard(provider = dns)
        }

        Spacer(modifier = Modifier.height(28.dp))

        InfoNote()

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun Header() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "NOTHING",
                color = NothingGray,
                fontSize = 12.sp,
                fontFamily = NothingFont,
                letterSpacing = 4.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "VPN",
                    color = NothingWhite,
                    fontSize = 34.sp,
                    fontFamily = NothingFont,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .size(8.dp)
                        .background(NothingRed, CircleShape)
                )
            }
        }
        DotMatrixLogo(size = 48.dp)
    }
}

@Composable
private fun DotMatrixLogo(size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val dotR = size.toPx() * 0.06f
        val gap = size.toPx() / 5f
        val offsetX = gap / 2f
        val offsetY = gap / 2f
        // Simple 5x5 dot pattern forming "N"
        val pattern = listOf(
            listOf(1, 0, 0, 0, 1),
            listOf(1, 1, 0, 0, 1),
            listOf(1, 0, 1, 0, 1),
            listOf(1, 0, 0, 1, 1),
            listOf(1, 0, 0, 0, 1)
        )
        for (r in pattern.indices) {
            for (c in pattern[r].indices) {
                if (pattern[r][c] == 1) {
                    drawCircle(
                        color = if (c == 4) Color(0xFFD71921) else Color.White,
                        radius = dotR,
                        center = Offset(offsetX + c * gap, offsetY + r * gap)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBlock(isRunning: Boolean, accent: Color, activeName: String, activeMode: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = if (isRunning) "PROTECTED" else "NOT PROTECTED",
            color = if (isRunning) NothingWhite else NothingGray,
            fontSize = 14.sp,
            fontFamily = NothingFont,
            letterSpacing = 6.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(accent, CircleShape)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = if (isRunning) {
                    when (activeMode) {
                        NothingVpnService.MODE_YOUTUBE -> "Для YouTube"
                        NothingVpnService.MODE_TELEGRAM -> "Для Telegram"
                        else -> "DNS via $activeName"
                    }
                } else "Tap to connect",
                color = NothingGray,
                fontSize = 13.sp,
                fontFamily = NothingFont,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
private fun PowerButton(isRunning: Boolean, accent: Color, onClick: () -> Unit) {
    val infinite = rememberInfiniteTransition(label = "pulse")
    val pulse by infinite.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    val rotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(18000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )

    val ringScale = if (isRunning) pulse else 1f

    Box(
        modifier = Modifier
            .size(240.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        // Outer dot ring (Nothing-style)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            val center = Offset(r, r)
            val dotCount = 60
            val ringR = r * 0.95f * ringScale
            for (i in 0 until dotCount) {
                val angle = Math.toRadians((i * 360.0 / dotCount) - 90.0 + if (isRunning) rotation.toDouble() else 0.0)
                val x = center.x + cos(angle).toFloat() * ringR
                val y = center.y + sin(angle).toFloat() * ringR
                val isAccent = i % 5 == 0
                val dotRadius = if (isAccent) r * 0.018f else r * 0.010f
                drawCircle(
                    color = if (isRunning && isAccent) Color(0xFFD71921) else if (isRunning) Color(0xFF555555) else Color(0xFF2E2E2E),
                    radius = dotRadius,
                    center = Offset(x, y)
                )
            }

            // Middle solid ring
            drawCircle(
                color = if (isRunning) Color(0xFF2A1010) else Color(0xFF161616),
                radius = r * 0.72f,
                style = Stroke(width = r * 0.04f)
            )

            // Accent arc when running
            if (isRunning) {
                drawArc(
                    color = Color(0xFFD71921),
                    startAngle = rotation - 90f,
                    sweepAngle = 120f,
                    useCenter = false,
                    topLeft = Offset(center.x - r * 0.72f, center.y - r * 0.72f),
                    size = androidx.compose.ui.geometry.Size(r * 1.44f, r * 1.44f),
                    style = Stroke(width = r * 0.04f, cap = StrokeCap.Round)
                )
            }
        }

        // Inner button
        Box(
            modifier = Modifier
                .size(150.dp)
                .clip(CircleShape)
                .background(if (isRunning) Color(0xFF140808) else Color(0xFF111111))
                .border(
                    width = 1.dp,
                    color = if (isRunning) NothingRed else Color(0xFF333333),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Power icon drawn with canvas
                PowerIcon(color = accent, size = 36.dp)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (isRunning) "ON" else "OFF",
                    color = if (isRunning) NothingWhite else NothingGray,
                    fontSize = 16.sp,
                    fontFamily = NothingFont,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp
                )
            }
        }
    }
}

@Composable
private fun PowerIcon(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = size.toPx() * 0.08f
        val r = size.toPx() * 0.38f
        val center = Offset(size.toPx() / 2f, size.toPx() / 2f + size.toPx() * 0.05f)
        // arc
        drawArc(
            color = color,
            startAngle = -60f,
            sweepAngle = 300f,
            useCenter = false,
            topLeft = Offset(center.x - r, center.y - r),
            size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        // line
        drawLine(
            color = color,
            start = Offset(center.x, center.y - r - size.toPx() * 0.08f),
            end = Offset(center.x, center.y - r * 0.15f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun TimerAndStats(isRunning: Boolean, elapsed: Long, bytesIn: Long, bytesOut: Long) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = formatElapsed(elapsed),
            color = if (isRunning) NothingWhite else Color(0xFF444444),
            fontSize = 28.sp,
            fontFamily = NothingFont,
            fontWeight = FontWeight.Light,
            letterSpacing = 4.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "CONNECTION TIME",
            color = NothingGray,
            fontSize = 10.sp,
            fontFamily = NothingFont,
            letterSpacing = 3.sp
        )

        Spacer(modifier = Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            StatItem(label = "DOWN", value = formatBytes(bytesIn))
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(36.dp)
                    .background(Color(0xFF2A2A2A))
            )
            StatItem(label = "UP", value = formatBytes(bytesOut))
        }
    }
}

@Composable
private fun StatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            color = NothingWhite,
            fontSize = 16.sp,
            fontFamily = NothingFont,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            color = NothingGray,
            fontSize = 10.sp,
            fontFamily = NothingFont,
            letterSpacing = 3.sp
        )
    }
}

@Composable
private fun ModeSelector(
    selectedMode: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "РЕЖИМ",
            color = NothingGray,
            fontSize = 11.sp,
            fontFamily = NothingFont,
            letterSpacing = 3.sp
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ModeCard(
                title = "DNS",
                subtitle = "dns.comss.one",
                selected = selectedMode == NothingVpnService.MODE_DNS,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(NothingVpnService.MODE_DNS) }
            )
            ModeCard(
                title = "ДЛЯ ЮТУБА",
                subtitle = "YouTube + сайты",
                selected = selectedMode == NothingVpnService.MODE_YOUTUBE,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(NothingVpnService.MODE_YOUTUBE) }
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        ModeCard(
            title = "ДЛЯ TELEGRAM",
            subtitle = "Telegram",
            selected = selectedMode == NothingVpnService.MODE_TELEGRAM,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            onClick = { onSelect(NothingVpnService.MODE_TELEGRAM) }
        )
    }
}

@Composable
private fun ModeCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color(0xFF161616) else Color(0xFF0D0D0D))
            .border(
                width = 1.dp,
                color = if (selected) NothingRed else Color(0xFF242424),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(if (selected) NothingRed else Color(0xFF333333), CircleShape)
            )
            Spacer(modifier = Modifier.width(9.dp))
            Text(
                text = title,
                color = if (selected) NothingWhite else NothingGray,
                fontSize = 14.sp,
                fontFamily = NothingFont,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            color = if (selected) Color(0xFFAAAAAA) else Color(0xFF555555),
            fontSize = 11.sp,
            fontFamily = NothingFont
        )
    }
}

@Composable
private fun DnsCard(provider: DnsProvider) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "DNS SERVER",
            color = NothingGray,
            fontSize = 11.sp,
            fontFamily = NothingFont,
            letterSpacing = 3.sp
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF161616))
                .border(
                    width = 1.dp,
                    color = NothingRed,
                    shape = RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(NothingRed, CircleShape)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = provider.name,
                    color = NothingWhite,
                    fontSize = 14.sp,
                    fontFamily = NothingFont,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = provider.label,
                color = Color(0xFFBBBBBB),
                fontSize = 12.sp,
                fontFamily = NothingFont
            )
        }
    }
}

@Composable
private fun InfoNote() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0D0D0D))
            .border(1.dp, Color(0xFF1E1E1E), RoundedCornerShape(14.dp))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(6.dp).background(NothingRed, CircleShape))
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "КАК ЭТО РАБОТАЕТ",
                color = NothingGray,
                fontSize = 10.sp,
                fontFamily = NothingFont,
                letterSpacing = 3.sp
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Режим DNS защищает запросы через dns.comss.one (109.73.193.146). Режимы «Для YouTube» и «Для Telegram» обходят блокировки этих сервисов локально, без удалённого сервера.",
            color = Color(0xFF8A8A8A),
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = NothingFont
        )
    }
}

private fun formatElapsed(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return "%02d:%02d:%02d".format(h, m, s)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    return "%.2f MB".format(mb)
}
