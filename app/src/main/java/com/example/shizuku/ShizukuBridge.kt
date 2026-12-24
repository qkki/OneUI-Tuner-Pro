package com.example.shizuku

import android.content.*
import android.content.pm.PackageManager
import android.os.*
import androidx.annotation.Keep
import com.example.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import rikka.shizuku.*
import java.io.BufferedReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

enum class ShizukuStatus { NOT_INSTALLED, SERVICE_NOT_RUNNING, PERMISSION_REQUIRED, READY }
data class ShellExecutionResult(val exitCode: Int, val stdout: String, val stderr: String) { val isSuccess get() = exitCode == 0 }

@Keep
class TunerShellService : ITunerShellService.Stub() {
    override fun destroy() = exitProcess(0)
    override fun exec(command: String): String {
        var p: java.lang.Process? = null
        val timedOut = AtomicBoolean(false)
        val watchdog = Thread {
            runCatching {
                Thread.sleep(30_000L)
                timedOut.set(true)
                p?.let { proc ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) proc.destroyForcibly() else proc.destroy()
                }
            }
        }.apply { isDaemon = true }
        return try {
            val proc = ProcessBuilder("sh", "-c", command).redirectErrorStream(false).start()
            p = proc
            watchdog.start()
            var err = ""
            val errReader = Thread {
                err = runCatching { proc.errorStream.bufferedReader().use(BufferedReader::readText) }.getOrDefault("")
            }.apply { isDaemon = true; start() }
            val out = runCatching { proc.inputStream.bufferedReader().use(BufferedReader::readText) }.getOrDefault("")
            errReader.join(2_000L)
            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            watchdog.interrupt()
            if (timedOut.get()) "-1\n$out\u0000指令执行超时${if (err.isNotBlank()) "：$err" else ""}"
            else "$code\n$out\u0000$err"
        } catch (t: Throwable) {
            watchdog.interrupt()
            "-1\n\u0000${t.message ?: "Execution failed"}"
        } finally {
            runCatching { p?.destroy() }
        }
    }
}

class ShizukuBridge(private val context: Context) {
    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        val SHIZUKU_PACKAGES = listOf(SHIZUKU_PACKAGE, "moe.shizuku.plus", "io.github.vvb2060.shizuku", "rikka.sui", "moe.shizuku.manager", "thedjchi.shizuku")
        private const val SHIZUKU_V23_PERMISSION = "moe.shizuku.manager.permission.API_V23"
        private const val REQ_CODE = 1085
        private const val BIND_TIMEOUT_MS = 8_000L
        private const val BIND_COOLDOWN_MS = 350L

        fun resolveStatus(binderAlive: Boolean, permGranted: Boolean, pkgInstalled: Boolean): ShizukuStatus = when {
            binderAlive && permGranted -> ShizukuStatus.READY
            binderAlive -> ShizukuStatus.PERMISSION_REQUIRED
            pkgInstalled -> ShizukuStatus.SERVICE_NOT_RUNNING
            else -> ShizukuStatus.NOT_INSTALLED
        }

        fun splitBatchChunks(commands: List<String>, maxItemsPerChunk: Int = 6, maxCharsPerChunk: Int = 1800): List<List<Int>> {
            if (commands.isEmpty()) return emptyList()
            val chunks = ArrayList<List<Int>>()
            var cur = ArrayList<Int>(maxItemsPerChunk)
            var curChars = 0
            for (i in commands.indices) {
                val len = commands[i].length
                val isolated = len > maxCharsPerChunk / 2
                if (cur.isNotEmpty() && (isolated || cur.size >= maxItemsPerChunk || curChars + len > maxCharsPerChunk)) {
                    chunks.add(cur)
                    cur = ArrayList(maxItemsPerChunk)
                    curChars = 0
                }
                cur.add(i)
                curChars += len
                if (isolated) {
                    chunks.add(cur)
                    cur = ArrayList(maxItemsPerChunk)
                    curChars = 0
                }
            }
            if (cur.isNotEmpty()) chunks.add(cur)
            return chunks
        }
    }

    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val bindMutex = Mutex()
    @Volatile private var boundService: ITunerShellService? = null
    @Volatile private var pendingBind: CompletableDeferred<ITunerShellService?>? = null
    @Volatile private var lastBindFailureAt = 0L
    @Volatile private var cachedPermGranted = false
    @Volatile private var registered = false
    @Volatile private var testExecutor: (suspend (String) -> ShellExecutionResult)? = null

    private val workerThread by lazy { HandlerThread("shizuku_ipc_worker").apply { start() } }
    private val workerHandler by lazy { Handler(workerThread.looper) }
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context.packageName, TunerShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("tuner_shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, s: IBinder?) {
            val svc = s?.takeIf { it.isBinderAlive && it.pingBinder() }?.let { ITunerShellService.Stub.asInterface(it) }
            boundService = svc
            pendingBind?.complete(svc)
            pendingBind = null
        }

        override fun onServiceDisconnected(n: ComponentName?) {
            boundService = null
            pendingBind?.complete(null)
            pendingBind = null
        }
    }

    private val binderRx = Shizuku.OnBinderReceivedListener {
        cachedPermGranted = false
        refreshStatus()
    }

    private val binderDead = Shizuku.OnBinderDeadListener {
        boundService = null
        pendingBind?.complete(null)
        pendingBind = null
        cachedPermGranted = false
        _status.value = resolveStatus(binderAlive = false, permGranted = false, pkgInstalled = isShizukuInstalled())
        // Re-arm sticky listener on worker thread to seamlessly catch Shizuku server restart
        runCatching {
            Shizuku.removeBinderReceivedListener(binderRx)
            Shizuku.addBinderReceivedListenerSticky(binderRx, workerHandler)
        }
    }

    private val permRx = Shizuku.OnRequestPermissionResultListener { c, g ->
        if (c == REQ_CODE) {
            cachedPermGranted = g == PackageManager.PERMISSION_GRANTED
            refreshStatus(grantedHint = cachedPermGranted)
        }
    }

    fun setTestExecutorForUnitTest(executor: (suspend (String) -> ShellExecutionResult)?) {
        testExecutor = executor
        cachedPermGranted = executor != null
        _status.value = if (executor != null) ShizukuStatus.READY else ShizukuStatus.NOT_INSTALLED
    }

    fun register() {
        if (registered) {
            refreshStatus()
            return
        }
        registered = true
        runCatching {
            // Best practice per RikkaApps/Shizuku: dispatch sticky binder handshake off the main thread
            Shizuku.addBinderDeadListener(binderDead, workerHandler)
            Shizuku.addRequestPermissionResultListener(permRx)
            Shizuku.addBinderReceivedListenerSticky(binderRx, workerHandler)
        }
        refreshStatus()
    }

    fun unregister() {
        registered = false
        prewarmScope.cancel()
        runCatching {
            Shizuku.removeBinderReceivedListener(binderRx)
            Shizuku.removeBinderDeadListener(binderDead)
            Shizuku.removeRequestPermissionResultListener(permRx)
            if (boundService != null) Shizuku.unbindUserService(userServiceArgs, serviceConn, true)
        }
        runCatching { workerThread.quitSafely() }
        boundService = null
        pendingBind = null
        cachedPermGranted = false
    }

    fun findInstalledShizukuPackage(): String? =
        SHIZUKU_PACKAGES.firstOrNull { pkg -> runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false) }
            ?: runCatching { context.packageManager.resolveContentProvider("$SHIZUKU_PACKAGE.shizuku", 0)?.packageName }.getOrNull()

    fun isShizukuInstalled() = findInstalledShizukuPackage() != null

    private fun ping() = testExecutor != null || runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun isServiceAlive(svc: ITunerShellService?): Boolean =
        svc != null && runCatching { svc.asBinder().let { it.isBinderAlive && it.pingBinder() } }.getOrDefault(false)

    fun isReadyFast(): Boolean = testExecutor != null || (_status.value == ShizukuStatus.READY && ping())

    private fun requestBinderIfNeeded() {
        if (ping()) return
        runCatching { Class.forName("rikka.sui.Sui").getMethod("init", String::class.java).invoke(null, context.packageName) }
        runCatching { ShizukuProvider.requestBinderForNonProviderProcess(context) }
    }

    private fun hasPerm(grantedHint: Boolean = false): Boolean = runCatching {
        if (testExecutor != null) return@runCatching true
        if (!ping()) return@runCatching false
        if (grantedHint || cachedPermGranted) return@runCatching true
        val ok = when {
            !Shizuku.isPreV11() -> Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            context.checkSelfPermission(SHIZUKU_V23_PERMISSION) == PackageManager.PERMISSION_GRANTED -> true
            Shizuku.getVersion() < 0 -> runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
            else -> false
        }
        if (ok) cachedPermGranted = true
        ok
    }.getOrDefault(false)

    fun refreshStatus(grantedHint: Boolean = false): ShizukuStatus {
        if (testExecutor != null) return ShizukuStatus.READY.also { _status.value = it }
        if (!ping()) {
            cachedPermGranted = false
            requestBinderIfNeeded()
        }
        val alive = ping()
        val perm = if (alive) hasPerm(grantedHint) else false
        val inst = alive || isShizukuInstalled()
        return resolveStatus(alive, perm, inst).also {
            _status.value = it
            if (it == ShizukuStatus.READY && !isServiceAlive(boundService)) {
                prewarmScope.launch { getOrBind() }
            }
        }
    }

    suspend fun awaitBinderAndRefresh(timeoutMs: Long = 900L): ShizukuStatus {
        var st = refreshStatus()
        if (st == ShizukuStatus.READY || st == ShizukuStatus.PERMISSION_REQUIRED) return st
        val deadline = System.currentTimeMillis() + timeoutMs
        var step = 0
        while (System.currentTimeMillis() < deadline) {
            delay(if (step < 4) 50L else 100L)
            step++
            if (step == 2 || step == 5 || step == 8) requestBinderIfNeeded()
            st = refreshStatus()
            if (st == ShizukuStatus.READY || st == ShizukuStatus.PERMISSION_REQUIRED) return st
        }
        return st
    }

    fun requestPermission(): ShizukuStatus {
        val st = refreshStatus()
        if (st == ShizukuStatus.PERMISSION_REQUIRED) runCatching { Shizuku.requestPermission(REQ_CODE) }
        return st
    }

    private suspend fun getOrBind(forceRebind: Boolean = false): ITunerShellService? = bindMutex.withLock {
        if (forceRebind) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConn, true) }
            boundService = null
        } else {
            boundService?.takeIf(::isServiceAlive)?.let { return@withLock it }
            boundService = null
        }

        if (!isReadyFast() && refreshStatus() != ShizukuStatus.READY) return@withLock null

        // Respect brief backoff cooldown to avoid rapid re-bind throttling on Android 16/17 & One UI 9
        val sinceFail = System.currentTimeMillis() - lastBindFailureAt
        if (lastBindFailureAt > 0L && sinceFail in 0 until BIND_COOLDOWN_MS) {
            delay(BIND_COOLDOWN_MS - sinceFail)
        }

        repeat(2) { attempt ->
            if (!ping()) {
                requestBinderIfNeeded()
                delay(200L)
            }
            if (!ping()) return@repeat
            val d = CompletableDeferred<ITunerShellService?>().also { pendingBind = it }
            val started = runCatching {
                Shizuku.bindUserService(userServiceArgs, serviceConn)
                true
            }.getOrDefault(false)
            if (!started) {
                pendingBind = null
                lastBindFailureAt = System.currentTimeMillis()
                if (attempt == 0) delay(280L)
                return@repeat
            }
            val bound = withTimeoutOrNull(BIND_TIMEOUT_MS) { d.await() }
            if (isServiceAlive(bound)) {
                lastBindFailureAt = 0L
                return@withLock bound
            }
            pendingBind = null
            lastBindFailureAt = System.currentTimeMillis()
            if (attempt == 0) delay(350L)
        }
        null
    }

    private fun parseExecPayload(raw: String): ShellExecutionResult {
        val nl = raw.indexOf('\n')
        if (nl < 0) return ShellExecutionResult(-1, "", raw)
        val payload = raw.substring(nl + 1)
        val sep = payload.indexOf('\u0000')
        return ShellExecutionResult(
            raw.substring(0, nl).trim().toIntOrNull() ?: -1,
            (if (sep >= 0) payload.substring(0, sep) else payload).trim(),
            (if (sep >= 0) payload.substring(sep + 1) else "").trim()
        )
    }

    suspend fun executeShell(command: String): ShellExecutionResult = withContext(Dispatchers.IO) {
        testExecutor?.let { return@withContext it(command) }
        var lastError = "Shizuku 服务未授权或未运行"
        repeat(2) { attempt ->
            val svc = getOrBind(forceRebind = attempt > 0)
            if (svc == null) {
                lastError = "Shizuku 服务连接超时，请确认 Shizuku 正在运行且未被系统休眠"
                if (attempt == 0) delay(250L)
                return@repeat
            }
            try {
                return@withContext parseExecPayload(svc.exec(command))
            } catch (e: DeadObjectException) {
                boundService = null
                lastError = "Shizuku 通道已断开，正在重连"
            } catch (e: TransactionTooLargeException) {
                return@withContext ShellExecutionResult(-1, "", "单次指令过长，请分批执行")
            } catch (t: Throwable) {
                boundService = null
                lastError = t.message ?: "IPC 调用异常"
            }
            if (attempt == 0) delay(250L)
        }
        ShellExecutionResult(-1, "", lastError)
    }

    suspend fun executeShellBatch(commands: List<String>): List<ShellExecutionResult> = withContext(Dispatchers.IO) {
        if (commands.size <= 1) return@withContext if (commands.isEmpty()) emptyList() else listOf(executeShell(commands.first()))
        val results = MutableList(commands.size) { ShellExecutionResult(-1, "", "未执行") }
        val chunks = splitBatchChunks(commands, maxItemsPerChunk = 6, maxCharsPerChunk = 1800)

        for (indices in chunks) {
            val marker = "__SHB_${System.nanoTime()}__"
            val script = buildString {
                indices.forEachIndexed { localIdx, cmdIdx ->
                    append("{ ").append(commands[cmdIdx]).append(" ; } >/dev/null 2>&1\n")
                    append("echo \"").append(marker).append(':').append(localIdx).append(":$?\"\n")
                }
            }
            val res = executeShell(script)
            val parsed = res.stdout.lineSequence()
                .filter { it.startsWith(marker) }
                .mapNotNull { l -> l.split(':').takeIf { it.size == 3 }?.let { p -> p[1].toIntOrNull()?.let { i -> p[2].toIntOrNull()?.let { c -> i to c } } } }
                .toMap()
            indices.forEachIndexed { localIdx, cmdIdx ->
                val code = parsed[localIdx] ?: if (res.isSuccess) 0 else res.exitCode
                results[cmdIdx] = ShellExecutionResult(code, "", if (code == 0) "" else res.stderr)
            }
        }
        results
    }
}
