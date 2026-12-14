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
    override fun exec(command: String): String = try {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(false).start()
        val timedOut = AtomicBoolean(false)
        val watchdog = Thread { runCatching { Thread.sleep(45_000L); timedOut.set(true); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) p.destroyForcibly() else p.destroy() } }.apply { isDaemon = true; start() }
        var err = ""
        val errReader = Thread { err = runCatching { p.errorStream.bufferedReader().use(BufferedReader::readText) }.getOrDefault("") }.apply { start() }
        val out = runCatching { p.inputStream.bufferedReader().use(BufferedReader::readText) }.getOrDefault("")
        errReader.join(2_000L); val code = runCatching { p.waitFor() }.getOrDefault(-1); watchdog.interrupt()
        if (timedOut.get()) "-1\n$out\u0000指令执行超时${if (err.isNotBlank()) "：$err" else ""}" else "$code\n$out\u0000$err"
    } catch (t: Throwable) { "-1\n\u0000${t.message ?: "Execution failed"}" }
}

class ShizukuBridge(private val context: Context) {
    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        val SHIZUKU_PACKAGES = listOf(SHIZUKU_PACKAGE, "moe.shizuku.plus", "io.github.vvb2060.shizuku", "rikka.sui", "moe.shizuku.manager")
        private const val SHIZUKU_V23_PERMISSION = "moe.shizuku.manager.permission.API_V23"
        private const val REQ_CODE = 1085

        fun resolveStatus(binderAlive: Boolean, permGranted: Boolean, pkgInstalled: Boolean): ShizukuStatus = when {
            binderAlive && permGranted -> ShizukuStatus.READY
            binderAlive -> ShizukuStatus.PERMISSION_REQUIRED
            pkgInstalled -> ShizukuStatus.SERVICE_NOT_RUNNING
            else -> ShizukuStatus.NOT_INSTALLED
        }
    }

    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED); val status: StateFlow<ShizukuStatus> = _status.asStateFlow()
    private val bindMutex = Mutex(); @Volatile private var boundService: ITunerShellService? = null; @Volatile private var pendingBind: CompletableDeferred<ITunerShellService?>? = null
    @Volatile private var cachedPermGranted = false
    @Volatile private var testExecutor: (suspend (String) -> ShellExecutionResult)? = null
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val userServiceArgs by lazy { Shizuku.UserServiceArgs(ComponentName(context.packageName, TunerShellService::class.java.name)).daemon(false).processNameSuffix("tuner_shell").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE) }
    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, s: IBinder?) { boundService = s?.let { ITunerShellService.Stub.asInterface(it) }; pendingBind?.complete(boundService); pendingBind = null }
        override fun onServiceDisconnected(n: ComponentName?) { boundService = null; pendingBind?.complete(null); pendingBind = null }
    }
    private val binderRx = Shizuku.OnBinderReceivedListener { refreshStatus() }
    private val binderDead = Shizuku.OnBinderDeadListener { boundService = null; cachedPermGranted = false; refreshStatus() }
    private val permRx = Shizuku.OnRequestPermissionResultListener { c, g -> if (c == REQ_CODE) { cachedPermGranted = g == PackageManager.PERMISSION_GRANTED; refreshStatus(grantedHint = cachedPermGranted) } }

    fun setTestExecutorForUnitTest(executor: (suspend (String) -> ShellExecutionResult)?) {
        testExecutor = executor
        cachedPermGranted = executor != null
        _status.value = if (executor != null) ShizukuStatus.READY else ShizukuStatus.NOT_INSTALLED
    }

    fun register() { runCatching { Shizuku.addBinderReceivedListenerSticky(binderRx); Shizuku.addBinderDeadListener(binderDead); Shizuku.addRequestPermissionResultListener(permRx) }; refreshStatus() }
    fun unregister() { prewarmScope.cancel(); runCatching { Shizuku.removeBinderReceivedListener(binderRx); Shizuku.removeBinderDeadListener(binderDead); Shizuku.removeRequestPermissionResultListener(permRx); if (boundService != null) Shizuku.unbindUserService(userServiceArgs, serviceConn, true) }; boundService = null; cachedPermGranted = false }
    fun findInstalledShizukuPackage(): String? = SHIZUKU_PACKAGES.firstOrNull { pkg -> runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false) } ?: runCatching { context.packageManager.resolveContentProvider("$SHIZUKU_PACKAGE.shizuku", 0)?.packageName }.getOrNull()
    fun isShizukuInstalled() = findInstalledShizukuPackage() != null
    private fun ping() = testExecutor != null || runCatching { Shizuku.pingBinder() }.getOrDefault(false)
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
        if (!ping()) { cachedPermGranted = false; requestBinderIfNeeded() }
        val alive = ping()
        val perm = if (alive) hasPerm(grantedHint) else false
        val inst = alive || isShizukuInstalled()
        return resolveStatus(alive, perm, inst).also {
            _status.value = it
            if (it == ShizukuStatus.READY && boundService == null) prewarmScope.launch { getOrBind() }
        }
    }

    suspend fun awaitBinderAndRefresh(timeoutMs: Long = 550L): ShizukuStatus {
        var st = refreshStatus()
        if (st == ShizukuStatus.READY || st == ShizukuStatus.PERMISSION_REQUIRED) return st
        val deadline = System.currentTimeMillis() + timeoutMs
        var step = 0
        while (System.currentTimeMillis() < deadline) {
            delay(if (step < 4) 40L else 75L)
            step++
            if (step == 2 || step == 5) requestBinderIfNeeded()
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

    private suspend fun getOrBind(): ITunerShellService? = bindMutex.withLock {
        boundService?.takeIf { it.asBinder().pingBinder() }?.let { return@withLock it }
        if (!isReadyFast() && refreshStatus() != ShizukuStatus.READY) return@withLock null
        val d = CompletableDeferred<ITunerShellService?>().also { pendingBind = it }
        if (!runCatching { Shizuku.bindUserService(userServiceArgs, serviceConn); true }.getOrDefault(false)) { pendingBind = null; return@withLock null }
        withTimeoutOrNull(4500L) { d.await() }
    }

    suspend fun executeShell(command: String): ShellExecutionResult = withContext(Dispatchers.IO) {
        testExecutor?.let { return@withContext it(command) }
        val svc = getOrBind() ?: return@withContext ShellExecutionResult(-1, "", "Shizuku 服务未授权或未运行")
        runCatching {
            val raw = svc.exec(command); val nl = raw.indexOf('\n'); if (nl < 0) return@runCatching ShellExecutionResult(-1, "", raw)
            val payload = raw.substring(nl + 1); val sep = payload.indexOf('\u0000')
            ShellExecutionResult(raw.substring(0, nl).trim().toIntOrNull() ?: -1, (if (sep >= 0) payload.substring(0, sep) else payload).trim(), (if (sep >= 0) payload.substring(sep + 1) else "").trim())
        }.getOrElse { boundService = null; ShellExecutionResult(-1, "", it.message ?: "IPC 调用异常") }
    }

    suspend fun executeShellBatch(commands: List<String>): List<ShellExecutionResult> = withContext(Dispatchers.IO) {
        if (commands.size <= 1) return@withContext if (commands.isEmpty()) emptyList() else listOf(executeShell(commands.first()))
        val results = MutableList(commands.size) { ShellExecutionResult(-1, "", "未执行") }
        val chunks = ArrayList<List<Int>>()
        var cur = ArrayList<Int>(12)
        var curChars = 0
        for (i in commands.indices) {
            val len = commands[i].length
            if (cur.isNotEmpty() && (cur.size >= 12 || curChars + len > 2400)) {
                chunks.add(cur)
                cur = ArrayList(12)
                curChars = 0
            }
            cur.add(i)
            curChars += len
        }
        if (cur.isNotEmpty()) chunks.add(cur)

        for (indices in chunks) {
            val marker = "__SHB_${System.nanoTime()}__"
            val script = buildString {
                indices.forEachIndexed { localIdx, cmdIdx ->
                    append("{ ").append(commands[cmdIdx]).append(" ; } >/dev/null 2>&1\necho \"").append(marker).append(':').append(localIdx).append(":$?\"\n")
                }
            }
            val res = executeShell(script)
            val parsed = res.stdout.lineSequence().filter { it.startsWith(marker) }.mapNotNull { l -> l.split(':').takeIf { it.size == 3 }?.let { p -> p[1].toIntOrNull()?.let { i -> p[2].toIntOrNull()?.let { c -> i to c } } } }.toMap()
            indices.forEachIndexed { localIdx, cmdIdx ->
                val code = parsed[localIdx] ?: if (res.isSuccess) 0 else res.exitCode
                results[cmdIdx] = ShellExecutionResult(code, "", if (code == 0) "" else res.stderr)
            }
        }
        results
    }
}
