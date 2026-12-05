package com.example.shizuku

import android.content.*
import android.content.pm.PackageManager
import android.os.*
import androidx.annotation.Keep
import com.example.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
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
        val watchdog = Thread {
            try {
                Thread.sleep(12_000L)
                timedOut.set(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) p.destroyForcibly() else p.destroy()
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true; start() }
        var err = ""
        val errReader = Thread { err = runCatching { p.errorStream.bufferedReader().use(BufferedReader::readText) }.getOrDefault("") }.apply { start() }
        val out = runCatching { p.inputStream.bufferedReader().use(BufferedReader::readText) }.getOrDefault("")
        errReader.join(2_000L)
        val code = runCatching { p.waitFor() }.getOrDefault(-1)
        watchdog.interrupt()
        if (timedOut.get()) "-1\nTIMEOUT\n指令执行超时" else "$code\n$out\u0000$err"
    } catch (t: Throwable) { "-1\n\u0000${t.message ?: "Execution failed"}" }
}

class ShizukuBridge(private val context: Context) {
    companion object { const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"; private const val REQ_CODE = 1085 }
    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()
    private val bindMutex = Mutex()
    @Volatile private var boundService: ITunerShellService? = null
    @Volatile private var pendingBind: CompletableDeferred<ITunerShellService?>? = null
    private val userServiceArgs by lazy { Shizuku.UserServiceArgs(ComponentName(context.packageName, TunerShellService::class.java.name)).daemon(false).processNameSuffix("tuner_shell").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE) }
    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, s: IBinder?) { boundService = s?.let { ITunerShellService.Stub.asInterface(it) }; pendingBind?.complete(boundService); pendingBind = null }
        override fun onServiceDisconnected(n: ComponentName?) { boundService = null; pendingBind?.complete(null); pendingBind = null }
    }
    private val binderRx = Shizuku.OnBinderReceivedListener { refreshStatus() }
    private val binderDead = Shizuku.OnBinderDeadListener { boundService = null; refreshStatus() }
    private val permRx = Shizuku.OnRequestPermissionResultListener { c, _ -> if (c == REQ_CODE) refreshStatus() }

    fun register() { runCatching { Shizuku.addBinderReceivedListenerSticky(binderRx); Shizuku.addBinderDeadListener(binderDead); Shizuku.addRequestPermissionResultListener(permRx) }; refreshStatus() }
    fun unregister() { runCatching { Shizuku.removeBinderReceivedListener(binderRx); Shizuku.removeBinderDeadListener(binderDead); Shizuku.removeRequestPermissionResultListener(permRx); if (boundService != null) Shizuku.unbindUserService(userServiceArgs, serviceConn, true) }; boundService = null }
    fun isShizukuInstalled() = runCatching { context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true }.getOrDefault(false)
    private fun ping() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    private fun hasPerm() = runCatching { !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    fun refreshStatus(): ShizukuStatus {
        val inst = isShizukuInstalled()
        if (inst && !ping()) runCatching { ShizukuProvider.requestBinderForNonProviderProcess(context) }
        return when { !inst -> ShizukuStatus.NOT_INSTALLED; !ping() -> ShizukuStatus.SERVICE_NOT_RUNNING; !hasPerm() -> ShizukuStatus.PERMISSION_REQUIRED; else -> ShizukuStatus.READY }.also { _status.value = it }
    }

    fun requestPermission() { if (refreshStatus() == ShizukuStatus.PERMISSION_REQUIRED) runCatching { Shizuku.requestPermission(REQ_CODE) } }

    private suspend fun getOrBind(): ITunerShellService? = bindMutex.withLock {
        boundService?.takeIf { it.asBinder().pingBinder() }?.let { return@withLock it }
        if (refreshStatus() != ShizukuStatus.READY) return@withLock null
        val d = CompletableDeferred<ITunerShellService?>().also { pendingBind = it }
        if (!runCatching { Shizuku.bindUserService(userServiceArgs, serviceConn); true }.getOrDefault(false)) { pendingBind = null; return@withLock null }
        withTimeoutOrNull(4500L) { d.await() }
    }

    suspend fun executeShell(command: String): ShellExecutionResult = withContext(Dispatchers.IO) {
        val svc = getOrBind() ?: return@withContext ShellExecutionResult(-1, "", "Shizuku 服务未授权或未运行")
        runCatching {
            val raw = svc.exec(command); val nl = raw.indexOf('\n')
            if (nl < 0) return@runCatching ShellExecutionResult(-1, "", raw)
            val payload = raw.substring(nl + 1); val sep = payload.indexOf('\u0000')
            ShellExecutionResult(raw.substring(0, nl).trim().toIntOrNull() ?: -1, (if (sep >= 0) payload.substring(0, sep) else payload).trim(), (if (sep >= 0) payload.substring(sep + 1) else "").trim())
        }.getOrElse { boundService = null; ShellExecutionResult(-1, "", it.message ?: "IPC 调用异常") }
    }

    suspend fun executeShellBatch(commands: List<String>): List<ShellExecutionResult> = withContext(Dispatchers.IO) {
        if (commands.isEmpty()) return@withContext emptyList()
        if (commands.size == 1) return@withContext listOf(executeShell(commands.first()))
        val results = MutableList(commands.size) { ShellExecutionResult(-1, "", "未执行") }
        var offset = 0
        for (chunk in commands.chunked(25)) {
            val marker = "__SHB_${System.nanoTime()}__"
            val script = buildString {
                chunk.forEachIndexed { idx, cmd ->
                    append("{ ").append(cmd).append(" ; } >/dev/null 2>&1\n")
                    append("echo \"").append(marker).append(':').append(idx).append(":$?\"\n")
                }
            }
            val res = executeShell(script)
            val parsed = HashMap<Int, Int>(chunk.size)
            res.stdout.lineSequence().forEach { line ->
                if (line.startsWith(marker)) {
                    val parts = line.split(':')
                    if (parts.size == 3) {
                        val idx = parts[1].toIntOrNull()
                        val code = parts[2].toIntOrNull()
                        if (idx != null && code != null) parsed[idx] = code
                    }
                }
            }
            for (idx in chunk.indices) {
                val code = parsed[idx] ?: if (res.isSuccess) 0 else res.exitCode
                results[offset + idx] = ShellExecutionResult(code, "", if (code == 0) "" else res.stderr)
            }
            offset += chunk.size
        }
        results
    }
}
