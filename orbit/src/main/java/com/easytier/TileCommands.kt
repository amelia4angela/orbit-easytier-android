package com.easytier

import android.content.Context
import android.widget.Toast
import com.easytier.jni.EasyTierManager
import com.easytier.net.NetState
import com.easytier.net.NetworkLifecycleManager
import com.easytier.net.NetworkLifecycleManager.StopResult
import com.easytier.net.VpnAuthState
import com.easytier.ui.ConfigState
import com.easytier.ui.T
import com.easytier.vpn.EasyTierVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 主线程接收意图。读取配置时再次点按可取消，已经提交的启动由状态机的 stop 作废。 */
internal object TileCommands {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pending: Job? = null
    private var target: TileAction? = null
    private var submitted = false
    private var revision = 0L
    // 配置只留在进程内，Intent 只携带一次性请求编号。
    internal data class Handoff(val id: Long, val action: TileAction, val config: ConfigState? = null)
    private var handoff: Handoff? = null

    fun consume(id: Long): Handoff? {
        val expected = handoff ?: return null
        if (id != expected.id) return null
        handoff = null
        return expected
    }

    fun click(context: Context, open: (Handoff?) -> Unit) {
        EasyTierManager.init(context)
        val manager = NetworkLifecycleManager.getInstance(context)
        val state = manager.state.value
        val zh = context.getSharedPreferences("easytier_lang", Context.MODE_PRIVATE)
            .getBoolean("lang_zh", true)
        val restricted = manager.backgroundRestricted.value
        val action = nextTileAction(state, target ?: handoff?.action, restricted)
        val stopping = pending?.takeIf { target == TileAction.STOP }
        val id = ++revision
        val needsStop = submitted || manager.isTunnelActive
        handoff = null
        if (stopping == null) pending?.cancel()
        target = action
        submitted = false
        pending = scope.launch {
            try {
                when (action) {
                    TileAction.AUTHORIZE -> {
                        handoff = Handoff(id, action)
                        open(handoff)
                    }
                    TileAction.STOP -> if (needsStop) manager.stopWithResult()
                    TileAction.START -> {
                        if (state is NetState.EstablishingTun && restricted) {
                            // 前台后仍由原监控任务重试，不提交第二次启动。
                            open(null)
                            return@launch
                        }
                        stopping?.join()
                        if (manager.state.value is NetState.Stopping) manager.state.first { it !is NetState.Stopping }
                        if (manager.state.value is NetState.CoreFailed &&
                            (state is NetState.Stopping || stopping != null)
                        ) return@launch
                        if (manager.state.value.tilePresentation(zh).action != TileAction.START) return@launch
                        // 冲突、建 TUN 失败等终态可能仍有核心；确认清理完成才允许启动。
                        if (EasyTierManager.isRunning && manager.stopWithResult() != StopResult.STOPPED) return@launch
                        if (id != revision) return@launch
                        val prefs = context.getSharedPreferences("easytier_state", Context.MODE_PRIVATE)
                        val name = prefs.getString("last_config_name", "default") ?: "default"
                        val before = manager.state.value
                        val generation = manager.requestGeneration
                        val config = withContext(Dispatchers.IO) {
                            val cfg = ConfigRepository.prepare(context, name) ?: return@withContext null
                            if (cfg.networkName.isBlank() || cfg.secret.isBlank() ||
                                cfg.server.isBlank() || cfg.port.isBlank()
                            ) return@withContext null
                            val authorized = cfg.noTun || manager.authState() == VpnAuthState.AUTHORIZED
                            StartConfig(cfg, TomlUtils.buildToml(cfg), authorized)
                        }
                        if (id != revision || manager.requestGeneration != generation ||
                            manager.state.value != before || manager.isTunnelActive ||
                            prefs.getString("last_config_name", "default") != name
                        ) return@launch
                        if (config == null) {
                            Toast.makeText(context, T("请检查网络配置", "Check your network profile", zh),
                                Toast.LENGTH_LONG).show()
                            open(null)
                        } else if (!config.authorized || state is NetState.CoreFailed ||
                            !prefs.getBoolean("privacy_accepted", false)
                        ) {
                            handoff = Handoff(id, action, config.state)
                            open(handoff)
                        } else {
                            EasyTierVpnService.langZh = zh
                            submitted = true
                            val cfg = config.state
                            manager.silentStart(cfg.instanceName.ifEmpty { "default" }, config.toml,
                                cfg.noTun, cfg.dnsServer.takeIf { cfg.dnsEnabled })
                                .onFailure { AppLogger.w("TileCommands", "Start failed: ${it.message}") }
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("TileCommands", "Tile command failed", e)
                if (id == revision) {
                    Toast.makeText(context, T("操作失败，请打开 Orbit 检查配置",
                        "Action failed. Check your profile in Orbit.", zh), Toast.LENGTH_LONG).show()
                    open(null)
                }
            } finally {
                if (id == revision) {
                    target = null
                    submitted = false
                }
            }
        }
    }

    private data class StartConfig(val state: ConfigState, val toml: String, val authorized: Boolean)
}
