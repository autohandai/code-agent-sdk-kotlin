package ai.autohand.sdk

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Deterministic JVM-based mock Autohand CLI subprocess used by integration tests.
 *
 * Exercises real OS pipes (`stdin`, `stdout`, `stderr`), NDJSON framing, concurrent control RPCs,
 * step decisions (`autohand.stepEnd` -> `autohand.stepDecision`), permission prompts, CLI-3 Swarm
 * and Dream RPCs, and pre-flight null-ID JSON-RPC startup errors.
 */
object FakeAutohandCli {
    private val outLock = Any()
    private val stepDecisionFutures = java.util.concurrent.ConcurrentHashMap<String, CompletableFuture<Boolean>>()
    private val controlLatch = CountDownLatch(1)

    @Volatile
    private var aborted = false

    fun createLauncherScript(tempDir: Path, extraJvmArgs: List<String> = emptyList()): Path {
        val javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toAbsolutePath()
        val loaderUrls = (FakeAutohandCli::class.java.classLoader as? java.net.URLClassLoader)
            ?.urLs
            ?.map { Path.of(it.toURI()).toAbsolutePath().toString() }
            ?.takeIf { it.isNotEmpty() }
        val classpath = loaderUrls?.joinToString(java.io.File.pathSeparator)
            ?: System.getProperty("java.class.path")
        val script = tempDir.resolve("fake-autohand-cli.sh")
        val jvmFlags = extraJvmArgs.joinToString(" ")
        Files.writeString(
            script,
            """
            #!/bin/sh
            exec "$javaBin" $jvmFlags -cp "$classpath" ai.autohand.sdk.FakeAutohandCli "$@"
            """.trimIndent() + "\n",
        )
        runCatching {
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"))
        }
        return script
    }

    @JvmStatic
    fun main(args: Array<String>) {
        // Simulate CLI-3 pre-flight null-ID JSON-RPC error when requested via env
        val startupErrCode = System.getenv("FAKE_CLI_STARTUP_ERROR_CODE")?.toIntOrNull()
        if (startupErrCode != null) {
            val msg = System.getenv("FAKE_CLI_STARTUP_ERROR_MESSAGE") ?: "Authentication required"
            System.err.println("pre-flight check failed")
            writeRaw(
                buildJsonObject {
                    put("jsonrpc", JsonPrimitive("2.0"))
                    put(
                        "error",
                        buildJsonObject {
                            put("code", JsonPrimitive(startupErrCode))
                            put("message", JsonPrimitive(msg))
                        },
                    )
                    put("id", JsonNull)
                },
            )
            exitProcess(1)
        }

        BufferedReader(InputStreamReader(System.`in`, StandardCharsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val req = AutohandAgentSdk.JsonCodec.parseToJsonElement(line) as? JsonObject ?: continue
                val method = (req["method"] as? JsonPrimitive)?.contentOrNull ?: continue
                val id = req["id"] ?: JsonNull
                val params = req["params"] as? JsonObject ?: JsonObject(emptyMap())

                handleRequest(method, id, params, args.toList())
            }
        }
    }

    private fun handleRequest(method: String, id: JsonElement, params: JsonObject, cliArgs: List<String>) {
        val ts = Instant.now().toString()
        when (method) {
            "autohand.prompt" -> {
                aborted = false
                val message = (params["message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val hostStopMode = ((params["stopWhen"] as? JsonObject)?.get("mode") as? JsonPrimitive)?.contentOrNull == "host"
                when {
                    message == "control-concurrency" -> {
                        Thread {
                            notify("autohand.agentStart", buildJsonObject {
                                put("sessionId", JsonPrimitive("sess-1"))
                                put("model", JsonPrimitive("fantail"))
                                put("workspace", JsonPrimitive("/ws"))
                                put("contextPercent", JsonPrimitive(12.5))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            controlLatch.await(5, TimeUnit.SECONDS)
                            notify("autohand.messageUpdate", buildJsonObject {
                                put("messageId", JsonPrimitive("m1"))
                                put("delta", JsonPrimitive("concurrent-ok"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            notify("autohand.turnEnd", buildJsonObject {
                                put("turnId", JsonPrimitive("t1"))
                                put("status", JsonPrimitive("completed"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            notify("autohand.agentEnd", buildJsonObject {
                                put("sessionId", JsonPrimitive("sess-1"))
                                put("reason", JsonPrimitive("completed"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                        }.start()
                    }

                    message == "step-control-flow" && hostStopMode -> {
                        Thread {
                            val step1Future = CompletableFuture<Boolean>()
                            stepDecisionFutures["step-1"] = step1Future
                            notify("autohand.stepEnd", buildJsonObject {
                                put("stepId", JsonPrimitive("step-1"))
                                put("timestamp", JsonPrimitive(ts))
                                put("step", buildJsonObject {
                                    put("stepNumber", JsonPrimitive(1))
                                    put("thought", JsonPrimitive("Inspecting README"))
                                    put("toolCalls", buildJsonArray {
                                        add(buildJsonObject {
                                            put("id", JsonPrimitive("tc-1"))
                                            put("tool", JsonPrimitive("read_file"))
                                            put("args", buildJsonObject { put("path", JsonPrimitive("README.md")) })
                                        })
                                    })
                                    put("toolResults", buildJsonArray {
                                        add(buildJsonObject {
                                            put("tool", JsonPrimitive("read_file"))
                                            put("success", JsonPrimitive(true))
                                            put("output", JsonPrimitive("# Autohand Kotlin SDK"))
                                        })
                                    })
                                })
                            })
                            val stopAfterStep1 = step1Future.get(5, TimeUnit.SECONDS)
                            if (stopAfterStep1) {
                                notify("autohand.messageUpdate", buildJsonObject {
                                    put("messageId", JsonPrimitive("m-step"))
                                    put("delta", JsonPrimitive("Paused cleanly at step 1"))
                                    put("timestamp", JsonPrimitive(ts))
                                })
                                notify("autohand.turnEnd", buildJsonObject {
                                    put("turnId", JsonPrimitive("t-step"))
                                    put("reason", JsonPrimitive("stop_condition"))
                                    put("timestamp", JsonPrimitive(ts))
                                })
                                respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                            }
                        }.start()
                    }

                    message == "permission-callback-flow" -> {
                        Thread {
                            notify("autohand.permissionRequest", buildJsonObject {
                                put("requestId", JsonPrimitive("perm-cb-1"))
                                put("tool", JsonPrimitive("run_command"))
                                put("description", JsonPrimitive("Execute ./gradlew test"))
                                put("context", buildJsonObject {
                                    put("command", JsonPrimitive("./gradlew test"))
                                })
                                put("timestamp", JsonPrimitive(ts))
                            })
                            controlLatch.await(5, TimeUnit.SECONDS)
                            notify("autohand.messageUpdate", buildJsonObject {
                                put("messageId", JsonPrimitive("m-perm"))
                                put("delta", JsonPrimitive("permission-granted"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            notify("autohand.turnEnd", buildJsonObject {
                                put("turnId", JsonPrimitive("t-perm"))
                                put("status", JsonPrimitive("completed"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                        }.start()
                    }

                    message == "slow-stream-for-cancel" -> {
                        Thread {
                            notify("autohand.messageStart", buildJsonObject {
                                put("messageId", JsonPrimitive("m-slow"))
                                put("role", JsonPrimitive("assistant"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            notify("autohand.messageUpdate", buildJsonObject {
                                put("messageId", JsonPrimitive("m-slow"))
                                put("delta", JsonPrimitive("chunk-1"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            controlLatch.await(5, TimeUnit.SECONDS)
                            notify("autohand.turnEnd", buildJsonObject {
                                put("turnId", JsonPrimitive("t-slow"))
                                put("reason", JsonPrimitive("aborted"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            notify("autohand.agentEnd", buildJsonObject {
                                put("sessionId", JsonPrimitive("sess-1"))
                                put("reason", JsonPrimitive("aborted"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                        }.start()
                    }

                    message == "malformed-step-end" -> {
                        notify("autohand.stepEnd", buildJsonObject {
                            put("stepId", JsonPrimitive("bad-step"))
                            put("timestamp", JsonPrimitive(ts))
                            put("step", buildJsonObject {
                                put("stepNumber", JsonPrimitive(0)) // Invalid: must be >= 1
                            })
                        })
                        notify("autohand.turnEnd", buildJsonObject {
                            put("turnId", JsonPrimitive("t-bad"))
                            put("status", JsonPrimitive("completed"))
                            put("timestamp", JsonPrimitive(ts))
                        })
                        respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                    }

                    message == "rejected-step-decision" && hostStopMode -> {
                        Thread {
                            val f = CompletableFuture<Boolean>()
                            stepDecisionFutures["reject-me"] = f
                            notify("autohand.stepEnd", buildJsonObject {
                                put("stepId", JsonPrimitive("reject-me"))
                                put("timestamp", JsonPrimitive(ts))
                                put("step", buildJsonObject {
                                    put("stepNumber", JsonPrimitive(1))
                                    put("toolCalls", buildJsonArray {})
                                    put("toolResults", buildJsonArray {})
                                })
                            })
                            f.get(5, TimeUnit.SECONDS)
                            notify("autohand.turnEnd", buildJsonObject {
                                put("turnId", JsonPrimitive("t-rej"))
                                put("reason", JsonPrimitive("aborted"))
                                put("timestamp", JsonPrimitive(ts))
                            })
                            respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                        }.start()
                    }

                    message.contains("Return only valid JSON.") -> {
                        val jsonOut = """{"summary":"Ready for release","risks":[{"title":"None","severity":"low"}]}"""
                        notify("autohand.messageEnd", buildJsonObject {
                            put("messageId", JsonPrimitive("m-json"))
                            put("content", JsonPrimitive(jsonOut))
                            put("aborted", JsonPrimitive(false))
                            put("timestamp", JsonPrimitive(ts))
                        })
                        notify("autohand.turnEnd", buildJsonObject {
                            put("turnId", JsonPrimitive("t-json"))
                            put("status", JsonPrimitive("completed"))
                            put("timestamp", JsonPrimitive(ts))
                        })
                        respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                    }

                    else -> {
                        emitRichCli3Notifications(ts, message)
                        respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                    }
                }
            }

            "autohand.stepDecision" -> {
                val stepId = (params["stepId"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val stop = (params["stop"] as? JsonPrimitive)?.booleanOrNull ?: false
                stepDecisionFutures.remove(stepId)?.complete(stop)
                if (stepId == "reject-me") {
                    respond(id, buildJsonObject { put("success", JsonPrimitive(false)) })
                } else {
                    respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
                }
            }

            "autohand.test.hang" -> {
                // Deliberately never respond to test RequestTimeoutException
            }

            "autohand.test.echoParams" -> {
                respond(id, params)
            }

            "autohand.permissionResponse" -> {
                controlLatch.countDown()
                respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
            }

            "autohand.abort" -> {
                aborted = true
                controlLatch.countDown()
                respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
            }

            "autohand.getState" -> {
                controlLatch.countDown()
                respond(id, buildJsonObject {
                    put("status", JsonPrimitive("idle"))
                    put("sessionId", JsonPrimitive("session-kt-1"))
                    put("model", JsonPrimitive(System.getenv("AUTOHAND_PROVIDER") ?: "fantail"))
                    put("workspace", JsonPrimitive(cliArgs.joinToString(" ")))
                    put("contextPercent", JsonPrimitive(14.2))
                    put("messageCount", JsonPrimitive(2))
                    put("authenticatedUser", buildJsonObject {
                        put("id", JsonPrimitive("usr-1"))
                        put("email", JsonPrimitive("dev@autohand.ai"))
                        put("name", JsonPrimitive("Kotlin Dev"))
                    })
                })
            }

            "autohand.getMessages" -> respond(id, buildJsonObject {
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("id", JsonPrimitive("msg-1"))
                        put("role", JsonPrimitive("assistant"))
                        put("content", JsonPrimitive("hello from kotlin"))
                        put("timestamp", JsonPrimitive(ts))
                        put("toolCalls", buildJsonArray {
                            add(buildJsonObject {
                                put("id", JsonPrimitive("call-1"))
                                put("name", JsonPrimitive("read_file"))
                                put("args", buildJsonObject { put("path", JsonPrimitive("build.gradle.kts")) })
                            })
                        })
                    })
                })
            })

            "autohand.getContextUsage" -> respond(id, buildJsonObject {
                put("systemPrompt", JsonPrimitive(100))
                put("tools", JsonPrimitive(200))
                put("messages", JsonPrimitive(300))
                put("mcpTools", JsonPrimitive(50))
                put("memoryFiles", JsonPrimitive(25))
                put("total", JsonPrimitive(675))
                put("contextWindow", JsonPrimitive(200_000))
                put("usagePercent", JsonPrimitive(0.34))
                put("isWarning", JsonPrimitive(false))
                put("isCritical", JsonPrimitive(false))
            })

            "autohand.getSupportedModels" -> respond(id, buildJsonObject {
                put("models", buildJsonArray {
                    add(buildJsonObject {
                        put("id", JsonPrimitive("fantail"))
                        put("displayName", JsonPrimitive("Fantail 2"))
                        put("provider", JsonPrimitive("autohandai"))
                    })
                })
            })

            "autohand.getSupportedCommands" -> respond(id, buildJsonObject {
                put("commands", buildJsonArray {
                    add(JsonPrimitive("help"))
                    add(JsonPrimitive("autoresearch"))
                    add(JsonPrimitive("deep-research"))
                    add(JsonPrimitive("swarm"))
                    add(JsonPrimitive("dream"))
                })
            })

            "autohand.getSupportedAgents" -> respond(id, buildJsonObject {
                put("agents", buildJsonArray {
                    add(buildJsonObject {
                        put("id", JsonPrimitive("reviewer"))
                        put("name", JsonPrimitive("reviewer"))
                        put("description", JsonPrimitive("Reviews Kotlin PRs"))
                        put("source", JsonPrimitive("extension"))
                        put("extensionId", JsonPrimitive("autohand.review"))
                    })
                })
            })

            "autohand.getToolsRegistry" -> respond(id, buildJsonObject {
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("name", JsonPrimitive("read_file"))
                        put("description", JsonPrimitive("Reads a file"))
                        put("source", JsonPrimitive("builtin"))
                    })
                })
                put("diagnostics", buildJsonArray {})
            })

            "autohand.getAccountInfo" -> respond(id, buildJsonObject {
                put("email", JsonPrimitive("dev@autohand.ai"))
                put("organization", JsonPrimitive("Autohand AI"))
                put("subscriptionType", JsonPrimitive("pro"))
            })

            "autohand.reset" -> respond(id, buildJsonObject {
                put("sessionId", JsonPrimitive("reset-session-kt"))
            })

            "autohand.browserCapabilities.set" -> respond(id, buildJsonObject {
                put("enabled", JsonPrimitive(true))
                put("protocolVersion", JsonPrimitive(2))
                put("tools", params["tools"] ?: buildJsonArray {})
            })

            "autohand.browserHandoff.create" -> respond(id, buildJsonObject {
                put("token", JsonPrimitive("bh-token-1"))
                put("sessionId", JsonPrimitive("sess-bh"))
                put("workspaceRoot", JsonPrimitive("/workspace"))
                put("createdAt", JsonPrimitive(ts))
                put("expiresAt", JsonPrimitive(ts))
                put("url", JsonPrimitive("https://autohand.ai/handoff/bh-token-1"))
            })

            "autohand.browserHandoff.attach", "autohand.browserHandoff.attachLatest" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("sessionId", JsonPrimitive("sess-bh"))
                put("workspaceRoot", JsonPrimitive("/workspace"))
                put("messageCount", JsonPrimitive(4))
            })

            // Swarm RPCs (7)
            "autohand.swarm.status", "autohand.swarm.start" -> respond(id, sampleSwarmSnapshot(params))
            "autohand.swarm.action" -> respond(id, buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("action", params["action"] ?: JsonPrimitive("status"))
                put("summary", JsonPrimitive("Swarm action applied"))
            })
            "autohand.swarm.post" -> respond(id, buildJsonObject {
                put("id", JsonPrimitive("post-1"))
                put("seq", JsonPrimitive(1))
                put("author", params["author"] ?: JsonPrimitive("coordinator"))
                put("mentions", buildJsonArray { add(JsonPrimitive("worker-1")) })
                put("body", params["body"] ?: JsonPrimitive(""))
                put("timestamp", JsonPrimitive(ts))
                put("kind", params["kind"] ?: JsonPrimitive("post"))
            })
            "autohand.swarm.diff" -> respond(id, buildJsonArray {
                add(buildJsonObject {
                    put("worker", JsonPrimitive("worker-1"))
                    put("workspaceMode", JsonPrimitive("share"))
                    put("workspacePath", JsonPrimitive("/tmp/share-1"))
                    put("stat", JsonPrimitive("1 file changed"))
                    put("diff", JsonPrimitive("+fun ok() = true"))
                    put("hasChanges", JsonPrimitive(true))
                })
            })
            "autohand.swarm.merge" -> respond(id, buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("worker", params["name"] ?: JsonPrimitive("worker-1"))
                put("merged", JsonPrimitive(true))
                put("backend", JsonPrimitive("worktree"))
                put("summary", JsonPrimitive("Merged cleanly"))
            })
            "autohand.swarm.shutdown" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
            })

            // Dream RPCs (7)
            "autohand.dream.status", "autohand.dream.config" -> respond(id, sampleDreamSnapshot())
            "autohand.dream.now" -> respond(id, buildJsonObject {
                put("summary", buildJsonObject {
                    put("startedAt", JsonPrimitive(ts))
                    put("finishedAt", JsonPrimitive(ts))
                    put("interrupted", JsonPrimitive(false))
                    put("savedCount", JsonPrimitive(1))
                    put("savedIds", buildJsonArray { add(JsonPrimitive("dream-1")) })
                    put("focus", JsonPrimitive("last-change"))
                })
                put("snapshot", sampleDreamSnapshot())
            })
            "autohand.dream.review" -> respond(id, buildJsonObject {
                put("entries", buildJsonArray {
                    add(buildJsonObject {
                        put("id", JsonPrimitive("dream-1"))
                        put("content", JsonPrimitive("Prefer LineFramer cursor compaction"))
                        put("tags", buildJsonArray { add(JsonPrimitive("performance")) })
                        put("anchors", buildJsonArray {
                            add(buildJsonObject {
                                put("file", JsonPrimitive("LineFramer.kt"))
                                put("line", JsonPrimitive(42))
                            })
                        })
                        put("confidence", JsonPrimitive("high"))
                        put("stale", JsonPrimitive(false))
                        put("createdAt", JsonPrimitive(ts))
                        put("updatedAt", JsonPrimitive(ts))
                    })
                })
                put("snapshot", sampleDreamSnapshot())
            })
            "autohand.dream.keep", "autohand.dream.dismiss" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("id", params["id"] ?: JsonPrimitive("dream-1"))
                put("snapshot", sampleDreamSnapshot())
            })
            "autohand.dream.prune" -> respond(id, buildJsonObject {
                put("expiredCount", JsonPrimitive(1))
                put("expiredIds", buildJsonArray { add(JsonPrimitive("dream-old")) })
                put("snapshot", sampleDreamSnapshot())
            })

            // Goals RPCs
            "autohand.goal.get" -> respond(id, buildJsonObject {
                put("version", JsonPrimitive(1))
                put("goal", buildJsonObject {
                    put("goalId", JsonPrimitive("goal-kt"))
                    put("objective", JsonPrimitive("Ship Kotlin SDK"))
                    put("status", JsonPrimitive("active"))
                    put("tokensUsed", JsonPrimitive(500))
                    put("timeUsedSeconds", JsonPrimitive(10))
                    put("createdAt", JsonPrimitive(1000))
                    put("updatedAt", JsonPrimitive(1010))
                })
                put("queue", buildJsonArray {})
                put("completed", buildJsonArray {})
                put("updatedAt", JsonPrimitive(1010))
            })
            "autohand.goal.create", "autohand.goal.update", "autohand.goal.clear",
            "autohand.goal.queue", "autohand.goal.startQueued" -> respond(id, buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("queue", buildJsonArray {})
                put("message", JsonPrimitive("tokenCleared=${params["token_budget"] is JsonNull}"))
            })
            "autohand.goal.listTemplates" -> respond(id, buildJsonArray {
                add(buildJsonObject {
                    put("name", JsonPrimitive("release"))
                    put("path", JsonPrimitive(".autohand/goals/release.md"))
                    put("allowCommands", JsonPrimitive(true))
                })
            })

            // Autoresearch RPCs
            "autohand.autoresearch.start" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("instruction", JsonPrimitive("Run benchmark"))
                put("active", JsonPrimitive(true))
            })
            "autohand.autoresearch.status" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("active", JsonPrimitive(true))
                put("statusText", JsonPrimitive("Active"))
                put("runsLogged", JsonPrimitive(2))
            })
            "autohand.autoresearch.stop" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("active", JsonPrimitive(false))
            })
            "autohand.autoresearch.history" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("attempts", buildJsonArray {})
            })
            "autohand.autoresearch.pareto" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("attemptIds", buildJsonArray { add(JsonPrimitive("att-1")) })
            })
            "autohand.autoresearch.pin" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("attemptId", params["attemptId"] ?: JsonPrimitive("att-1"))
                put("pinned", params["pinned"] ?: JsonPrimitive(true))
            })
            "autohand.autoresearch.prune" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("applied", JsonPrimitive(false))
                put("candidates", buildJsonArray {})
                put("bytesFreed", JsonPrimitive(0))
                put("remainingBytes", JsonPrimitive(1024))
            })

            // Auto-mode RPCs
            "autohand.automode.start" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("sessionId", JsonPrimitive("auto-kt-1"))
            })
            "autohand.automode.status" -> respond(id, buildJsonObject {
                put("active", JsonPrimitive(true))
                put("paused", JsonPrimitive(false))
            })
            "autohand.automode.pause", "autohand.automode.resume", "autohand.automode.cancel" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
            })
            "autohand.automode.getLog" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("iterations", buildJsonArray {})
            })

            // Skills, MCP, Hooks, Session History
            "autohand.getSkillsRegistry" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("skills", buildJsonArray {
                    add(buildJsonObject {
                        put("id", JsonPrimitive("kotlin-coroutines"))
                        put("name", JsonPrimitive("Kotlin Coroutines"))
                        put("description", JsonPrimitive("Structured concurrency patterns"))
                        put("category", JsonPrimitive("kotlin"))
                    })
                })
                put("categories", buildJsonArray {})
            })
            "autohand.installSkill" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("skillName", params["skillName"] ?: JsonPrimitive("kotlin-coroutines"))
                put("path", JsonPrimitive(".agents/skills/kotlin-coroutines"))
            })
            "autohand.mcp.listServers" -> respond(id, buildJsonObject {
                put("servers", buildJsonArray {
                    add(buildJsonObject {
                        put("name", JsonPrimitive("github"))
                        put("status", JsonPrimitive("connected"))
                        put("toolCount", JsonPrimitive(3))
                    })
                })
            })
            "autohand.mcp.listTools" -> respond(id, buildJsonObject {
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("name", JsonPrimitive("list_prs"))
                        put("description", JsonPrimitive("List pull requests"))
                        put("serverName", JsonPrimitive("github"))
                    })
                })
            })
            "autohand.mcp.getServerConfigs" -> respond(id, buildJsonObject {
                put("configs", buildJsonArray {})
            })
            "autohand.hooks.getHooks" -> respond(id, buildJsonObject {
                put("settings", buildJsonObject {
                    put("enabled", JsonPrimitive(true))
                    put("hooks", buildJsonArray {})
                })
            })
            "autohand.hooks.addHook" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("hookId", JsonPrimitive("hk-1"))
            })
            "autohand.hooks.testHook" -> respond(id, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("stdout", JsonPrimitive("hook ok"))
                put("exitCode", JsonPrimitive(0))
                put("testMode", JsonPrimitive(true))
            })
            "autohand.getSession" -> {
                val sid = (params["sessionId"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (sid == "missing") {
                    respond(id, buildJsonObject {
                        put("success", JsonPrimitive(false))
                        put("error", JsonPrimitive("Session not found"))
                    })
                } else {
                    respond(id, buildJsonObject {
                        put("success", JsonPrimitive(true))
                        put("sessionId", JsonPrimitive(sid))
                        put("projectName", JsonPrimitive("kotlin-sdk"))
                        put("model", JsonPrimitive("fantail"))
                        put("messageCount", JsonPrimitive(1))
                        put("status", JsonPrimitive("completed"))
                        put("createdAt", JsonPrimitive(ts))
                        put("lastActiveAt", JsonPrimitive(ts))
                        put("messages", buildJsonArray {})
                        put("workspaceRoot", JsonPrimitive("/workspace"))
                    })
                }
            }

            else -> respond(id, buildJsonObject { put("success", JsonPrimitive(true)) })
        }
    }

    private fun emitRichCli3Notifications(ts: String, message: String) {
        notify("autohand.agentStart", buildJsonObject {
            put("sessionId", JsonPrimitive("session-kt-1"))
            put("model", JsonPrimitive("fantail"))
            put("workspace", JsonPrimitive("/workspace"))
            put("contextPercent", JsonPrimitive(8.5))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.ping", buildJsonObject { put("timestamp", JsonPrimitive(ts)) })
        notify("autohand.updateAvailable", buildJsonObject {
            put("currentVersion", JsonPrimitive("0.9.14"))
            put("latestVersion", JsonPrimitive("0.9.15"))
            put("channel", JsonPrimitive("stable"))
            put("updateCommand", JsonPrimitive("autohand update"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.swarmUpdate", buildJsonObject {
            put("snapshot", sampleSwarmSnapshot(JsonObject(emptyMap())))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.dreamUpdate", buildJsonObject {
            put("snapshot", sampleDreamSnapshot())
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.schedule.triggered", buildJsonObject {
            put("prompt", JsonPrimitive("Check CI"))
            put("scheduleId", JsonPrimitive("sched-1"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.skillAttachment", buildJsonObject {
            put("receipt", buildJsonObject { put("skill", JsonPrimitive("kotlin")) })
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.peerUpdate", buildJsonObject {
            put("event", buildJsonObject { put("peerId", JsonPrimitive("p1")) })
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.resourceUpdate", buildJsonObject {
            put("event", buildJsonObject { put("resource", JsonPrimitive("cpu")) })
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.hook.rateLimit", buildJsonObject {
            put("error", JsonPrimitive("429 Too Many Requests"))
            put("code", JsonPrimitive("RATE_LIMIT"))
            put("retryAfterMs", JsonPrimitive(1500))
            put("httpStatus", JsonPrimitive(429))
            put("model", JsonPrimitive("fantail"))
            put("provider", JsonPrimitive("autohandai"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.hook.programStatus", buildJsonObject {
            put("state", JsonPrimitive("working"))
            put("title", JsonPrimitive("Compiling Kotlin"))
            put("progress", JsonPrimitive(0.75))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.hook.subagentStart", buildJsonObject {
            put("subagentId", JsonPrimitive("sub-1"))
            put("subagentName", JsonPrimitive("verifier"))
            put("subagentType", JsonPrimitive("review"))
            put("status", JsonPrimitive("running"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.hook.subagentStop", buildJsonObject {
            put("subagentId", JsonPrimitive("sub-1"))
            put("subagentName", JsonPrimitive("verifier"))
            put("subagentType", JsonPrimitive("review"))
            put("success", JsonPrimitive(true))
            put("duration", JsonPrimitive(42.0))
            put("status", JsonPrimitive("completed"))
            put("reason", JsonPrimitive("iteration_limit"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.hook.computerUseStart", buildJsonObject {
            put("runId", JsonPrimitive("cu-1"))
            put("status", JsonPrimitive("running"))
            put("action", JsonPrimitive("screenshot"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.hook.reviewCompleted", buildJsonObject {
            put("event", JsonPrimitive("review:completed"))
            put("sessionId", JsonPrimitive("session-kt-1"))
            put("success", JsonPrimitive(true))
            put("duration", JsonPrimitive(120.5))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.hook.stop", buildJsonObject {
            put("tokensUsed", JsonPrimitive(512))
            put("tokensUsageStatus", JsonPrimitive("actual"))
            put("toolCallsCount", JsonPrimitive(1))
            put("duration", JsonPrimitive(95.0))
            put("outcome", JsonPrimitive("completed"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.toolStart", buildJsonObject {
            put("toolName", JsonPrimitive("read_file"))
            put("toolId", JsonPrimitive("t-1"))
            put("parentToolId", JsonPrimitive("script-1"))
            put("args", buildJsonObject { put("path", JsonPrimitive("README.md")) })
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.toolEnd", buildJsonObject {
            put("toolName", JsonPrimitive("read_file"))
            put("toolId", JsonPrimitive("t-1"))
            put("parentToolId", JsonPrimitive("script-1"))
            put("interrupted", JsonPrimitive(false))
            put("success", JsonPrimitive(true))
            put("output", JsonPrimitive("ok"))
            put("timestamp", JsonPrimitive(ts))
        })
        // Malformed hook must degrade safely to UnknownNotification without crashing reader
        notify("autohand.hook.preTool", buildJsonObject {
            put("toolId", JsonPrimitive(999))
            put("timestamp", JsonPrimitive(ts))
        })
        // Future unknown CLI notification with array params preserved verbatim
        notifyRaw("autohand.futureArrayEvent", JsonArray(listOf(JsonPrimitive("v1"), JsonPrimitive("v2"))))

        val replyText = if (message == "echo-large") "K".repeat(150_000) else "hello from kotlin"
        notify("autohand.messageStart", buildJsonObject {
            put("messageId", JsonPrimitive("m1"))
            put("role", JsonPrimitive("assistant"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.messageUpdate", buildJsonObject {
            put("messageId", JsonPrimitive("m1"))
            put("delta", JsonPrimitive(replyText))
            put("thought", JsonPrimitive("Formulating concise answer"))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.messageEnd", buildJsonObject {
            put("messageId", JsonPrimitive("m1"))
            put("content", JsonPrimitive(replyText))
            put("aborted", JsonPrimitive(false))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.turnEnd", buildJsonObject {
            put("turnId", JsonPrimitive("turn-1"))
            put("status", JsonPrimitive("completed"))
            put("tokensUsed", JsonPrimitive(512))
            put("tokensUsageStatus", JsonPrimitive("actual"))
            put("durationMs", JsonPrimitive(95))
            put("contextPercent", JsonPrimitive(8.5))
            put("timestamp", JsonPrimitive(ts))
        })
        notify("autohand.agentEnd", buildJsonObject {
            put("sessionId", JsonPrimitive("session-kt-1"))
            put("reason", JsonPrimitive("completed"))
            put("timestamp", JsonPrimitive(ts))
        })
    }

    private fun sampleSwarmSnapshot(params: JsonObject): JsonObject = buildJsonObject {
        put("active", JsonPrimitive(true))
        put("id", JsonPrimitive("swarm-1"))
        put("title", params["title"] ?: JsonPrimitive("Kotlin SDK Swarm"))
        put("coordinatorProvider", JsonPrimitive("autohandai"))
        put("coordinatorModel", JsonPrimitive("fantail"))
        put("members", buildJsonArray {})
        put("board", buildJsonArray {})
        put("totalTokensUsed", JsonPrimitive(1024))
        put("totalCostUsd", JsonPrimitive(0.02))
        put("updatedAt", JsonPrimitive(1_735_000_000L))
    }

    private fun sampleDreamSnapshot(): JsonObject = buildJsonObject {
        put("state", JsonPrimitive("armed"))
        put("enabled", JsonPrimitive(true))
        put("idleTimeoutMs", JsonPrimitive(300_000L))
        put("isDreaming", JsonPrimitive(false))
        put("lastActivityAt", JsonPrimitive(1_735_000_000L))
        put("totalSavedInSession", JsonPrimitive(1))
        put("dreamsToday", JsonPrimitive(1))
        put("maxDreamsPerDay", JsonPrimitive(5))
        put("unreviewedCount", JsonPrimitive(1))
        put("activeLenses", buildJsonArray { add(JsonPrimitive("health")) })
    }

    private fun notify(method: String, params: JsonObject) {
        notifyRaw(method, params)
    }

    private fun notifyRaw(method: String, params: JsonElement) {
        writeRaw(
            buildJsonObject {
                put("jsonrpc", JsonPrimitive("2.0"))
                put("method", JsonPrimitive(method))
                put("params", params)
            },
        )
    }

    private fun respond(id: JsonElement, result: JsonElement) {
        writeRaw(
            buildJsonObject {
                put("jsonrpc", JsonPrimitive("2.0"))
                put("id", id)
                put("result", result)
            },
        )
    }

    private fun writeRaw(obj: JsonObject) {
        synchronized(outLock) {
            println(AutohandAgentSdk.JsonCodec.encodeToString(JsonObject.serializer(), obj))
            System.out.flush()
        }
    }
}
