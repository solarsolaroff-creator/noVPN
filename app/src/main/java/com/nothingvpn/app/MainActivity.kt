package com.nothingvpn.app

import android.Manifest
import android.app.Activity
import android.content.Intent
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

class MainActivity : ComponentActivity() {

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
        requestNotifIfNeeded()
        setContent {
            NothingVpnTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = NothingBlack) {
                    VpnScreen(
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
    onConnectRequest: (String) -> Unit,
    onDisconnectRequest: () -> Unit
) {
    val dns = DnsProviders.default
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nothing_vpn", android.content.Context.MODE_PRIVATE) }
    var mode by remember {
        mutableStateOf(prefs.getString("vpn_mode", NothingVpnService.MODE_BYEDPI) ?: NothingVpnService.MODE_BYEDPI)
    }

    var isRunning by remember { mutableStateOf(NothingVpnService.running.get()) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var bytesIn by remember { mutableLongStateOf(0L) }
    var bytesOut by remember { mutableLongStateOf(0L) }
    var activeName by remember { mutableStateOf(NothingVpnService.activeDnsName.get()) }
    var activeMode by remember { mutableStateOf(NothingVpnService.activeMode.get()) }
    var errorText by remember { mutableStateOf(NothingVpnService.lastError.get()) }

    // Poll service state (simple & reliable without binding)
    LaunchedEffect(Unit) {
        while (true) {
            isRunning = NothingVpnService.running.get()
            activeName = NothingVpnService.activeDnsName.get()
            activeMode = NothingVpnService.activeMode.get()
            errorText = NothingVpnService.lastError.get()
            bytesIn = NothingVpnService.bytesIn.get()
            bytesOut = NothingVpnService.bytesOut.get()
            val since = NothingVpnService.connectedSince.get()
            elapsed = if (isRunning && since > 0) System.currentTimeMillis() - since else 0L
            delay(1000)
        }
    }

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

        StatusBlock(isRunning = isRunning, accent = accent, activeName = activeName, activeMode = activeMode)

        if (!isRunning && errorText != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = errorText ?: "",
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

        TimerAndStats(isRunning = isRunning, elapsed = elapsed, bytesIn = bytesIn, bytesOut = bytesOut)

        Spacer(modifier = Modifier.height(36.dp))

        ModeSelector(
            selectedMode = mode,
            enabled = !isRunning,
            onSelect = {
                mode = it
                prefs.edit().putString("vpn_mode", it).apply()
            }
        )

        Spacer(modifier = Modifier.height(28.dp))

        if (mode != NothingVpnService.MODE_BYEDPI) {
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
                    if (activeMode == NothingVpnService.MODE_BYEDPI) "Для YouTube" else "DNS via $activeName"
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
                selected = selectedMode == NothingVpnService.MODE_BYEDPI,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(NothingVpnService.MODE_BYEDPI) }
            )
        }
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
            text = "Режим DNS защищает запросы через dns.comss.one (109.73.193.146). Режим «Для YouTube» дополнительно обходит блокировки YouTube и зарубежных сайтов локально, без удалённого сервера.",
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
