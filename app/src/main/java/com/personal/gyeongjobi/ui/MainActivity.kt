package com.personal.gyeongjobi.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.personal.gyeongjobi.data.EventType
import com.personal.gyeongjobi.data.ExpenseEntity
import com.personal.gyeongjobi.data.FilterConfig
import com.personal.gyeongjobi.data.RecordStatus
import com.personal.gyeongjobi.data.RelationType
import com.personal.gyeongjobi.parser.WooriNotificationParser
import com.personal.gyeongjobi.parser.AdditionalBank
import com.personal.gyeongjobi.data.BankNotificationPreferences
import com.personal.gyeongjobi.service.WooriNotificationService
import com.personal.gyeongjobi.service.NotificationConnection
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {

    private var sharedTextState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }

        handleIncomingShareIntent(intent)

        setContent {
            val appColorScheme = lightColorScheme(
                primary = Color(0xFF0067AC),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFD4E9FF),
                onPrimaryContainer = Color(0xFF001E38),
                secondary = Color(0xFF2B5C8F),
                background = Color(0xFFF6F8FB),
                surface = Color.White
            )
            MaterialTheme(colorScheme = appColorScheme) {
                GyeongjobiAppScreen(
                    incomingSharedText = sharedTextState.value,
                    onConsumeSharedText = { sharedTextState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                sharedTextState.value = text
            }
        }
    }
}

enum class MainTab(val title: String) {
    PENDING("확인 대기"),
    LEDGER("경조비 장부"),
    STATS("통계/인물"),
    SETTINGS("백업/설정")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GyeongjobiAppScreen(
    vm: MainViewModel = viewModel(),
    incomingSharedText: String? = null,
    onConsumeSharedText: () -> Unit = {}
) {
    val context = LocalContext.current
    val allExpenses by vm.allExpenses.collectAsStateWithLifecycle()
    val filterConfig by vm.filterConfig.collectAsStateWithLifecycle()
    val toastMsg by vm.toastMessage.collectAsStateWithLifecycle()

    LaunchedEffect(incomingSharedText) {
        if (!incomingSharedText.isNullOrBlank()) {
            vm.testSingleNotificationText(incomingSharedText)
            onConsumeSharedText()
        }
    }

    LaunchedEffect(toastMsg) {
        toastMsg?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.clearToast()
        }
    }

    val pendingList = remember(allExpenses) {
        allExpenses.filter { it.status == RecordStatus.PENDING }
    }
    val confirmedList = remember(allExpenses) {
        allExpenses.filter { it.status == RecordStatus.CONFIRMED }
    }

    var currentTab by remember { mutableStateOf(MainTab.PENDING) }
    var editingExpense by remember { mutableStateOf<ExpenseEntity?>(null) }
    var showManualAddDialog by remember { mutableStateOf(false) }
    var detectedClipboardText by remember { mutableStateOf<String?>(null) }

    val listenerDeclared = remember { isNotificationServiceDeclaredInManifest(context) }
    val listenerConnected by NotificationConnection.connected.collectAsStateWithLifecycle()
    val installedVersion = remember(context) {
        @Suppress("DEPRECATION")
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }
    var hasNotificationAccess by remember {
        mutableStateOf(NotificationConnection.hasAccess(context))
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationAccess = NotificationConnection.hasAccess(context)
                if (hasNotificationAccess) NotificationConnection.requestIfNeeded(context)
                // 클립보드에 '[출금]' 텍스트가 복사되어 있으면 자동 감지
                val clip = readWithdrawalTextFromClipboard(context)
                if (clip != null && allExpenses.none { it.rawNotificationText == clip.replace(Regex("\\s+"), " ").trim() }) {
                    detectedClipboardText = clip
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "경조비 가계부" + (installedVersion?.let { " · v$it" } ?: ""),
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp
                        )
                        Text(
                            text = "확정 ${confirmedList.size}건 (${WooriNotificationParser.formatWon(confirmedList.sumOf { it.amount })}) · 대기 ${pendingList.size}건",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showManualAddDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "직접 내역 추가",
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = Color.White
                )
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                MainTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (tab == MainTab.PENDING && pendingList.isNotEmpty()) {
                                        Badge { Text(pendingList.size.toString()) }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = when (tab) {
                                        MainTab.PENDING -> Icons.Default.NotificationsActive
                                        MainTab.LEDGER -> Icons.Default.MenuBook
                                        MainTab.STATS -> Icons.Default.PieChart
                                        MainTab.SETTINGS -> Icons.Default.Settings
                                    },
                                    contentDescription = tab.title
                                )
                            }
                        },
                        label = { Text(tab.title) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (listenerDeclared && hasNotificationAccess && !listenerConnected) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("알림 접근은 허용됨 · 연결 대기", modifier = Modifier.weight(1f), fontSize = 12.sp)
                        TextButton(onClick = { NotificationConnection.requestIfNeeded(context) }) {
                            Text("다시 연결")
                        }
                    }
                }
            }
            if (listenerDeclared && !hasNotificationAccess) {
                NotificationPermissionBanner(
                    onOpenSettings = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
            }

            if (detectedClipboardText != null) {
                ClipboardDetectedBanner(
                    clipText = detectedClipboardText!!,
                    onImport = {
                        vm.testSingleNotificationText(detectedClipboardText!!)
                        detectedClipboardText = null
                    },
                    onDismiss = { detectedClipboardText = null }
                )
            }

            when (currentTab) {
                MainTab.PENDING -> PendingTabScreen(
                    pendingList = pendingList,
                    onConfirmClick = { editingExpense = it },
                    onDeleteClick = { vm.deleteExpense(it) },
                    onSimulateBatch = { vm.simulateNotificationBatch() },
                    onTestSingleText = { vm.testSingleNotificationText(it) },
                    onClearAllPending = { vm.deleteAllPending() }
                )

                MainTab.LEDGER -> ConfirmedLedgerTabScreen(
                    confirmedList = confirmedList,
                    onEditClick = { editingExpense = it },
                    onDeleteClick = { vm.deleteExpense(it) },
                    onAddManualClick = { showManualAddDialog = true }
                )

                MainTab.STATS -> StatisticsTabScreen(
                    confirmedList = confirmedList
                )

                MainTab.SETTINGS -> BackupAndSettingsTabScreen(
                    vm = vm,
                    filterConfig = filterConfig,
                    listenerDeclared = listenerDeclared,
                    hasNotificationAccess = hasNotificationAccess,
                    onOpenNotificationSettings = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
            }
        }
    }

    if (editingExpense != null) {
        ConfirmOrEditExpenseDialog(
            initialExpense = editingExpense!!,
            onDismiss = { editingExpense = null },
            onSave = { bank, name, amount, date, eventType, relationType, memo ->
                vm.confirmOrUpdateExpense(
                    expense = editingExpense!!,
                    bankName = bank,
                    recipientName = name,
                    amount = amount,
                    transactionDate = date,
                    eventType = eventType,
                    relationType = relationType,
                    memo = memo
                )
                editingExpense = null
            },
            onDelete = {
                vm.deleteExpense(editingExpense!!)
                editingExpense = null
            }
        )
    }

    if (showManualAddDialog) {
        ManualAddExpenseDialog(
            onDismiss = { showManualAddDialog = false },
            onAdd = { bank, name, amount, date, eventType, relationType, memo ->
                vm.addManualExpense(bank, name, amount, date, eventType, relationType, memo)
                showManualAddDialog = false
            }
        )
    }
}

@Composable
fun ClipboardDetectedBanner(
    clipText: String,
    onImport: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📋 복사된 우리WON뱅킹 출금 문구 감지됨",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = Color(0xFF1B5E20)
                )
                TextButton(onClick = onDismiss) {
                    Text("닫기", fontSize = 11.sp)
                }
            }
            Text(
                text = clipText,
                fontSize = 11.sp,
                color = Color(0xFF2E7D32),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = onImport,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("이 출금 내역 바로 분석하여 추가하기", fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun NotificationPermissionBanner(onOpenSettings: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF4E5))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = Color(0xFFE65100)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "은행 앱 알림 연동 권한이 필요합니다",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = Color(0xFF4E342E)
                )
                Text(
                    text = "권한을 허용하면 출금 알림 중 개인 경조비 내역만 자동으로 모아줍니다.",
                    fontSize = 12.sp,
                    color = Color(0xFF6D4C41)
                )
            }
            TextButton(onClick = onOpenSettings) {
                Text("권한 설정", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun PendingTabScreen(
    pendingList: List<ExpenseEntity>,
    onConfirmClick: (ExpenseEntity) -> Unit,
    onDeleteClick: (ExpenseEntity) -> Unit,
    onSimulateBatch: () -> Unit,
    onTestSingleText: (String) -> Unit,
    onClearAllPending: () -> Unit
) {
    var showSimulatorSheet by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "새로 감지된 후보 (${pendingList.size}건)",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { showSimulatorSheet = !showSimulatorSheet },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(if (showSimulatorSheet) "입력창 닫기" else "알림 문구 붙여넣기/테스트", fontSize = 12.sp)
                }
                if (pendingList.isNotEmpty()) {
                    TextButton(onClick = onClearAllPending) {
                        Text("모두 비우기", fontSize = 12.sp, color = Color(0xFFC62828))
                    }
                }
            }
        }

        if (showSimulatorSheet) {
            NotificationSimulatorCard(
                onSimulateBatch = onSimulateBatch,
                onTestSingleText = onTestSingleText
            )
        }

        if (pendingList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.CheckCircleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(54.dp),
                        tint = Color(0xFF90A4AE)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "확인 대기 중인 출금 알림이 없습니다.",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        color = Color(0xFF455A64)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "연동 은행에서 설정 금액이 개인에게 송금되면 후보가 여기에 표시됩니다. 우리WON뱅킹 알림은 복사·공유로도 분석할 수 있습니다.",
                        fontSize = 13.sp,
                        color = Color(0xFF78909C)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onSimulateBatch) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("예시 알림 데이터로 지금 바로 테스트해보기")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(pendingList, key = { it.id }) { item ->
                    PendingExpenseCard(
                        expense = item,
                        onConfirm = { onConfirmClick(item) },
                        onDelete = { onDeleteClick(item) }
                    )
                }
            }
        }
    }
}

@Composable
fun NotificationSimulatorCard(
    onSimulateBatch: () -> Unit,
    onTestSingleText: (String) -> Unit
) {
    var sampleInput by remember {
        mutableStateOf("[출금] 신한조창헌 100,000원 1002-957-741***계좌 잔액 3,519,561원 10/27 05:36:06")
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF3FF))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "우리WON뱅킹 알림 문구 직접 등록 / 테스트",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = Color(0xFF004B87)
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = sampleInput,
                onValueChange = { sampleInput = it },
                label = { Text("알림 원문 붙여넣기") },
                modifier = Modifier.fillMaxWidth(),
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onTestSingleText(sampleInput) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("위 문구 파싱·등록", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onSimulateBatch,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("샘플 10건 테스트", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun PendingExpenseCard(
    expense: ExpenseEntity,
    onConfirm: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = expense.bankName,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = expense.recipientName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "(적요: ${expense.rawDescription})",
                        fontSize = 11.sp,
                        color = Color.Gray
                    )
                }
                Text(
                    text = WooriNotificationParser.formatWon(expense.amount),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "일시: ${expense.transactionDate} ${expense.transactionTime} · 출처: ${expense.source.label}",
                fontSize = 12.sp,
                color = Color(0xFF607D8B)
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFC62828))
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("경조비 아님")
                }
                Button(
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("경조비 확정")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmedLedgerTabScreen(
    confirmedList: List<ExpenseEntity>,
    onEditClick: (ExpenseEntity) -> Unit,
    onDeleteClick: (ExpenseEntity) -> Unit,
    onAddManualClick: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedEventFilter by remember { mutableStateOf<EventType?>(null) }

    val filtered = remember(confirmedList, searchQuery, selectedEventFilter) {
        confirmedList.filter { item ->
            val matchesEvent = selectedEventFilter == null || item.eventType == selectedEventFilter
            val q = searchQuery.trim()
            val matchesQuery = q.isEmpty() ||
                item.recipientName.contains(q, ignoreCase = true) ||
                item.bankName.contains(q, ignoreCase = true) ||
                item.memo.contains(q, ignoreCase = true) ||
                item.relationType.label.contains(q, ignoreCase = true)
            matchesEvent && matchesQuery
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("이름, 은행, 관계, 메모로 검색") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "지우기")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                FilterChip(
                    selected = selectedEventFilter == null,
                    onClick = { selectedEventFilter = null },
                    label = { Text("전체 (${confirmedList.size})") }
                )
            }
            items(EventType.entries) { type ->
                FilterChip(
                    selected = selectedEventFilter == type,
                    onClick = {
                        selectedEventFilter = if (selectedEventFilter == type) null else type
                    },
                    label = { Text("${type.emoji} ${type.label}") }
                )
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "조회된 경조비 총 ${filtered.size}건",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
                Text(
                    text = WooriNotificationParser.formatWon(filtered.sumOf { it.amount }),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "표시할 경조비 확정 내역이 없습니다.",
                        color = Color.Gray,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(onClick = onAddManualClick) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("직접 내역 추가하기")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.id }) { item ->
                    ConfirmedExpenseRowCard(
                        expense = item,
                        onClick = { onEditClick(item) },
                        onDelete = { onDeleteClick(item) }
                    )
                }
            }
        }
    }
}

@Composable
fun ConfirmedExpenseRowCard(
    expense: ExpenseEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${expense.eventType.emoji} ${expense.eventType.label}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "· ${expense.relationType.label}",
                        fontSize = 12.sp,
                        color = Color(0xFF546E7A)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = Color(0xFFECEFF1),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = expense.bankName,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF37474F)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = expense.recipientName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                }
                if (expense.memo.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = expense.memo,
                        fontSize = 12.sp,
                        color = Color(0xFF455A64)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${expense.transactionDate} ${expense.transactionTime}",
                    fontSize = 11.sp,
                    color = Color(0xFF90A4AE)
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = WooriNotificationParser.formatWon(expense.amount),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp,
                    color = Color(0xFF1A237E)
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "삭제",
                        tint = Color(0xFFB0BEC5)
                    )
                }
            }
        }
    }
}

@Composable
fun StatisticsTabScreen(confirmedList: List<ExpenseEntity>) {
    val totalAmount = remember(confirmedList) { confirmedList.sumOf { it.amount } }
    val byEvent = remember(confirmedList) {
        confirmedList.groupBy { it.eventType }
            .mapValues { (_, list) -> list.sumOf { it.amount } to list.size }
            .entries
            .sortedByDescending { it.value.first }
    }
    val byRelation = remember(confirmedList) {
        confirmedList.groupBy { it.relationType }
            .mapValues { (_, list) -> list.sumOf { it.amount } to list.size }
            .entries
            .sortedByDescending { it.value.first }
    }
    val byPerson = remember(confirmedList) {
        confirmedList.groupBy { "${it.recipientName} (${it.bankName})" }
            .mapValues { (_, list) -> list.sumOf { it.amount } to list.size }
            .entries
            .sortedByDescending { it.value.first }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "누적 경조비 지출 총액",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = WooriNotificationParser.formatWon(totalAmount),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "총 ${confirmedList.size}건 · 인물 ${byPerson.size}명",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("경조 구분별 지출", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    if (byEvent.isEmpty()) {
                        Text("확정된 내역이 없습니다.", fontSize = 13.sp, color = Color.Gray)
                    } else {
                        byEvent.forEach { (eventType, pair) ->
                            val (sum, count) = pair
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${eventType.emoji} ${eventType.label} (${count}건)", fontSize = 14.sp)
                                Text(
                                    WooriNotificationParser.formatWon(sum),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("관계별 지출", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    if (byRelation.isEmpty()) {
                        Text("확정된 내역이 없습니다.", fontSize = 13.sp, color = Color.Gray)
                    } else {
                        byRelation.forEach { (relationType, pair) ->
                            val (sum, count) = pair
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${relationType.label} (${count}건)", fontSize = 14.sp)
                                Text(
                                    WooriNotificationParser.formatWon(sum),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("인물별 누적 경조비 내역", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    if (byPerson.isEmpty()) {
                        Text("확정된 내역이 없습니다.", fontSize = 13.sp, color = Color.Gray)
                    } else {
                        byPerson.forEach { (personKey, pair) ->
                            val (sum, count) = pair
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("$personKey · ${count}회", fontSize = 14.sp)
                                Text(
                                    WooriNotificationParser.formatWon(sum),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BackupAndSettingsTabScreen(
    vm: MainViewModel,
    filterConfig: FilterConfig,
    listenerDeclared: Boolean,
    hasNotificationAccess: Boolean,
    onOpenNotificationSettings: () -> Unit
) {
    val context = LocalContext.current
    val bankPreferences = remember(context) { BankNotificationPreferences(context) }
    var customManWonInput by remember { mutableStateOf("") }
    val todayCompact = remember { LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) }

    val sampleTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) vm.writeSampleTemplateToUri(uri)
    }

    val importCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importPastHistoryCsvFromUri(uri, applyFilterOnBankExport = true)
    }

    val exportBackupJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) vm.exportFullBackupJsonToUri(uri)
    }

    val importBackupJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importBackupJsonFromUri(uri)
    }

    val exportAllCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) vm.exportAllExpensesCsvToUri(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("경조비 수집 금액 단위 설정", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "체크된 금액 단위가 개인에게 출금되었을 때만 경조비 후보로 수집합니다.",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                    Switch(
                        checked = filterConfig.filterByAmountEnabled,
                        onCheckedChange = { vm.setFilterByAmountEnabled(it) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filterConfig.allAvailableAmounts.forEach { amount ->
                        val isSelected = filterConfig.enabledAmounts.contains(amount)
                        val isCustom = filterConfig.customAmounts.contains(amount)
                        val labelText = if (amount % 10_000L == 0L) {
                            "${amount / 10_000L}만원"
                        } else {
                            WooriNotificationParser.formatWon(amount)
                        }

                        FilterChip(
                            selected = isSelected,
                            onClick = { vm.toggleAmountFilter(amount) },
                            label = { Text(labelText) },
                            trailingIcon = if (isCustom) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "삭제",
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { vm.removeCustomAmountFilter(amount) }
                                    )
                                }
                            } else null
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customManWonInput,
                        onValueChange = { customManWonInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("직접 금액 추가 (단위: 만원, 예: 25)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val manWon = customManWonInput.toLongOrNull()
                            if (manWon != null && manWon > 0) {
                                vm.addCustomAmountFilter(manWon * 10_000L)
                                customManWonInput = ""
                            }
                        }
                    ) {
                        Text("추가")
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("과거 내역 업로드 (전용 양식 & 우리은행 내역)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "앱 전용 CSV 양식 또는 우리은행에서 내려받은 거래내역 CSV 파일을 모두 지원합니다. 타행이체(예: 신한조창헌)도 은행과 이름을 자동으로 분리해 가져옵니다.",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { sampleTemplateLauncher.launch("과거내역_업로드_양식.csv") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("과거 내역 업로드용 CSV 양식 내려받기")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { importCsvLauncher.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("과거 내역 CSV 파일 업로드 (전용양식 / 우리은행내역)")
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("내 기기 백업 및 복원", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "경조비 장부 전체 내역과 맞춤 금액 필터 설정을 내 기기에 JSON 파일로 백업하거나 엑셀(CSV)로 내보낼 수 있습니다.",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { exportBackupJsonLauncher.launch("경조비내역_백업_$todayCompact.json") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("기기 백업 저장(JSON)", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { importBackupJsonLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("백업 불러오기(복원)", fontSize = 12.sp)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { exportAllCsvLauncher.launch("경조비장부_전체_$todayCompact.csv") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.TableView, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("엑셀용 전체 경조비 장부 내보내기 (CSV)")
                }
            }
        }

        if (listenerDeclared) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("알림 연동 상태", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            text = if (hasNotificationAccess) "정상 작동 중 (알림 연동 허용됨)" else "권한 미허용 (알림 연동 필요)",
                            fontSize = 12.sp,
                            color = if (hasNotificationAccess) Color(0xFF2E7D32) else Color(0xFFC62828)
                        )
                    }
                    OutlinedButton(onClick = onOpenNotificationSettings) {
                        Text("권한 설정 열기")
                    }
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("다른 은행 알림 · 시험 지원", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "우리WON뱅킹은 그대로 작동합니다. 사용하는 은행만 켜세요. " +
                            "송금 완료·받는 분·금액이 명확한 알림을 확인 대기로 저장합니다. " +
                            "추가 은행은 알림 수신 시각을 사용합니다.",
                        fontSize = 12.sp
                    )
                    AdditionalBank.entries.forEach { bank ->
                        var enabled by remember(bank) { mutableStateOf(bankPreferences.isEnabled(bank)) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(bank.displayName)
                            Switch(checked = enabled, onCheckedChange = {
                                bankPreferences.setEnabled(bank, it)
                                enabled = it
                            })
                        }
                    }
                }
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Play 프로텍트 통과 모드 작동 중", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color(0xFF1B5E20))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "현재 설치된 버전은 Play 프로텍트의 민감권한 하드차단을 방지한 안전 버전입니다.\n" +
                        "1) 우리WON뱅킹 알림 문구를 복사한 뒤 앱을 열면 자동 감지됩니다.\n" +
                        "2) 텍스트를 '공유하기 → 경조비 가계부'로 보내면 즉시 등록됩니다.\n" +
                        "3) MacroDroid 등 자동화 앱에서 'com.personal.gyeongjobi.ACTION_NOTIFICATION_RELAY' 브로드캐스트로 전달하면 백그라운드 자동 수집됩니다.",
                        fontSize = 12.sp,
                        color = Color(0xFF455A64)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConfirmOrEditExpenseDialog(
    initialExpense: ExpenseEntity,
    onDismiss: () -> Unit,
    onSave: (String, String, Long, String, EventType, RelationType, String) -> Unit,
    onDelete: () -> Unit
) {
    var bankName by remember { mutableStateOf(initialExpense.bankName) }
    var recipientName by remember { mutableStateOf(initialExpense.recipientName) }
    var amountText by remember { mutableStateOf(initialExpense.amount.toString()) }
    var dateText by remember { mutableStateOf(initialExpense.transactionDate) }
    var selectedEvent by remember { mutableStateOf(initialExpense.eventType) }
    var selectedRelation by remember { mutableStateOf(initialExpense.relationType) }
    var memo by remember { mutableStateOf(initialExpense.memo) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initialExpense.status == RecordStatus.PENDING) "경조비 내역 확정 및 분류" else "경조비 내역 수정",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = bankName,
                        onValueChange = { bankName = it },
                        label = { Text("은행") },
                        singleLine = true,
                        modifier = Modifier.weight(0.42f)
                    )
                    OutlinedTextField(
                        value = recipientName,
                        onValueChange = { recipientName = it },
                        label = { Text("이름 (받는분)") },
                        singleLine = true,
                        modifier = Modifier.weight(0.58f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("금액(원)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.5f)
                    )
                    OutlinedTextField(
                        value = dateText,
                        onValueChange = { dateText = it },
                        label = { Text("일자 (YYYY-MM-DD)") },
                        singleLine = true,
                        modifier = Modifier.weight(0.5f)
                    )
                }

                Text("경조 구분", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    EventType.entries.forEach { type ->
                        FilterChip(
                            selected = selectedEvent == type,
                            onClick = { selectedEvent = type },
                            label = { Text("${type.emoji} ${type.label}", fontSize = 12.sp) }
                        )
                    }
                }

                Text("관계", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    RelationType.entries.forEach { rel ->
                        FilterChip(
                            selected = selectedRelation == rel,
                            onClick = { selectedRelation = rel },
                            label = { Text(rel.label, fontSize = 12.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = memo,
                    onValueChange = { memo = it },
                    label = { Text("메모") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = amountText.toLongOrNull() ?: initialExpense.amount
                    if (recipientName.isNotBlank() && amt > 0L) {
                        onSave(bankName, recipientName, amt, dateText, selectedEvent, selectedRelation, memo)
                    }
                }
            ) {
                Text("확정 저장")
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFC62828))
                ) {
                    Text("내역 삭제")
                }
                TextButton(onClick = onDismiss) {
                    Text("취소")
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManualAddExpenseDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String, Long, String, EventType, RelationType, String) -> Unit
) {
    var bankName by remember { mutableStateOf("우리") }
    var recipientName by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("100000") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var selectedEvent by remember { mutableStateOf(EventType.MARRIAGE) }
    var selectedRelation by remember { mutableStateOf(RelationType.FRIEND) }
    var memo by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("경조비 지출 직접 추가", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = bankName,
                        onValueChange = { bankName = it },
                        label = { Text("은행") },
                        singleLine = true,
                        modifier = Modifier.weight(0.42f)
                    )
                    OutlinedTextField(
                        value = recipientName,
                        onValueChange = { recipientName = it },
                        label = { Text("이름 (받는분)") },
                        singleLine = true,
                        modifier = Modifier.weight(0.58f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("금액(원)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.5f)
                    )
                    OutlinedTextField(
                        value = dateText,
                        onValueChange = { dateText = it },
                        label = { Text("일자 (YYYY-MM-DD)") },
                        singleLine = true,
                        modifier = Modifier.weight(0.5f)
                    )
                }

                Text("경조 구분", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    EventType.entries.forEach { type ->
                        FilterChip(
                            selected = selectedEvent == type,
                            onClick = { selectedEvent = type },
                            label = { Text("${type.emoji} ${type.label}", fontSize = 12.sp) }
                        )
                    }
                }

                Text("관계", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    RelationType.entries.forEach { rel ->
                        FilterChip(
                            selected = selectedRelation == rel,
                            onClick = { selectedRelation = rel },
                            label = { Text(rel.label, fontSize = 12.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = memo,
                    onValueChange = { memo = it },
                    label = { Text("메모") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = amountText.toLongOrNull() ?: 0L
                    if (recipientName.isNotBlank() && amt > 0L) {
                        onAdd(bankName, recipientName, amt, dateText, selectedEvent, selectedRelation, memo)
                    }
                }
            ) {
                Text("추가")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소")
            }
        }
    )
}

fun isNotificationServiceDeclaredInManifest(context: Context): Boolean {
    return runCatching {
        val cn = ComponentName(context, WooriNotificationService::class.java)
        context.packageManager.getServiceInfo(cn, PackageManager.MATCH_ALL)
        true
    }.getOrDefault(false)
}

fun isNotificationServiceEnabled(context: Context): Boolean {
    val cn = ComponentName(context, WooriNotificationService::class.java)
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
    return flat != null && flat.contains(cn.flattenToString())
}

fun readWithdrawalTextFromClipboard(context: Context): String? {
    return runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        if (!text.isNullOrBlank() && text.contains("[출금]")) text else null
    }.getOrNull()
}
