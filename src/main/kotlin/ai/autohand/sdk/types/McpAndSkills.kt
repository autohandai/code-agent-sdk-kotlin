package ai.autohand.sdk.types

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Built-in tool names matching CLI-3 tool registry identifiers.
 */
@Serializable
public enum class Tool(public val cliValue: String) {
    @SerialName("read_file") READ_FILE("read_file"),
    @SerialName("write_file") WRITE_FILE("write_file"),
    @SerialName("append_file") APPEND_FILE("append_file"),
    @SerialName("apply_patch") APPLY_PATCH("apply_patch"),
    @SerialName("find") FIND("find"),
    @SerialName("search") SEARCH("search"),
    @SerialName("search_replace") SEARCH_REPLACE("search_replace"),
    @SerialName("search_with_context") SEARCH_WITH_CONTEXT("search_with_context"),
    @SerialName("semantic_search") SEMANTIC_SEARCH("semantic_search"),
    @SerialName("list_tree") LIST_TREE("list_tree"),
    @SerialName("file_stats") FILE_STATS("file_stats"),
    @SerialName("create_directory") CREATE_DIRECTORY("create_directory"),
    @SerialName("delete_path") DELETE_PATH("delete_path"),
    @SerialName("rename_path") RENAME_PATH("rename_path"),
    @SerialName("copy_path") COPY_PATH("copy_path"),
    @SerialName("multi_file_edit") MULTI_FILE_EDIT("multi_file_edit"),
    @SerialName("run_command") RUN_COMMAND("run_command"),
    @SerialName("custom_command") CUSTOM_COMMAND("custom_command"),
    @SerialName("git_status") GIT_STATUS("git_status"),
    @SerialName("git_diff") GIT_DIFF("git_diff"),
    @SerialName("git_diff_range") GIT_DIFF_RANGE("git_diff_range"),
    @SerialName("git_log") GIT_LOG("git_log"),
    @SerialName("git_add") GIT_ADD("git_add"),
    @SerialName("git_commit") GIT_COMMIT("git_commit"),
    @SerialName("git_branch") GIT_BRANCH("git_branch"),
    @SerialName("git_switch") GIT_SWITCH("git_switch"),
    @SerialName("git_stash") GIT_STASH("git_stash"),
    @SerialName("git_stash_list") GIT_STASH_LIST("git_stash_list"),
    @SerialName("git_stash_pop") GIT_STASH_POP("git_stash_pop"),
    @SerialName("git_stash_apply") GIT_STASH_APPLY("git_stash_apply"),
    @SerialName("git_stash_drop") GIT_STASH_DROP("git_stash_drop"),
    @SerialName("git_merge") GIT_MERGE("git_merge"),
    @SerialName("git_rebase") GIT_REBASE("git_rebase"),
    @SerialName("git_cherry_pick") GIT_CHERRY_PICK("git_cherry_pick"),
    @SerialName("git_fetch") GIT_FETCH("git_fetch"),
    @SerialName("git_pull") GIT_PULL("git_pull"),
    @SerialName("git_push") GIT_PUSH("git_push"),
    @SerialName("auto_commit") AUTO_COMMIT("auto_commit"),
    @SerialName("git_apply_patch") GIT_APPLY_PATCH("git_apply_patch"),
    @SerialName("git_worktree_list") GIT_WORKTREE_LIST("git_worktree_list"),
    @SerialName("git_worktree_add") GIT_WORKTREE_ADD("git_worktree_add"),
    @SerialName("git_worktree_remove") GIT_WORKTREE_REMOVE("git_worktree_remove"),
    @SerialName("web_search") WEB_SEARCH("web_search"),
    @SerialName("notebook_read") NOTEBOOK_READ("notebook_read"),
    @SerialName("notebook_edit") NOTEBOOK_EDIT("notebook_edit"),
    @SerialName("add_dependency") ADD_DEPENDENCY("add_dependency"),
    @SerialName("remove_dependency") REMOVE_DEPENDENCY("remove_dependency"),
    @SerialName("save_memory") SAVE_MEMORY("save_memory"),
    @SerialName("recall_memory") RECALL_MEMORY("recall_memory"),
    @SerialName("plan") PLAN("plan"),
    @SerialName("todo_write") TODO_WRITE("todo_write"),
    @SerialName("format_file") FORMAT_FILE("format_file"),
    @SerialName("format_directory") FORMAT_DIRECTORY("format_directory"),
    @SerialName("list_formatters") LIST_FORMATTERS("list_formatters"),
    @SerialName("check_formatting") CHECK_FORMATTING("check_formatting"),
    @SerialName("lint_file") LINT_FILE("lint_file"),
    @SerialName("lint_directory") LINT_DIRECTORY("lint_directory"),
    @SerialName("list_linters") LIST_LINTERS("list_linters");
}

/**
 * Community skill-registry and installation contracts (`autohand.getSkillsRegistry`, `autohand.installSkill`).
 */
public object CommunitySkills {
    @Serializable
    public data class RegistryParams(
        public val forceRefresh: Boolean? = null,
    ) {
        public companion object {
            public fun cached(): RegistryParams = RegistryParams(null)
        }
    }

    @Serializable
    public data class Skill(
        public val id: String,
        public val name: String,
        public val description: String,
        public val category: String,
        public val tags: List<String>? = null,
        public val rating: Double? = null,
        public val downloadCount: Int? = null,
        public val isFeatured: Boolean? = null,
        public val isCurated: Boolean? = null,
    )

    @Serializable
    public data class Category(
        public val name: String,
        public val count: Int,
    )

    @Serializable
    public data class RegistryResult(
        public val success: Boolean,
        public val skills: List<Skill> = emptyList(),
        public val categories: List<Category> = emptyList(),
        public val error: String? = null,
    )

    @Serializable
    public enum class Scope(public val cliValue: String) {
        @SerialName("user") USER("user"),
        @SerialName("project") PROJECT("project");
    }

    @Serializable
    public data class InstallParams(
        public val skillName: String,
        public val scope: Scope,
        public val force: Boolean? = null,
    ) {
        init {
            require(skillName.isNotBlank()) { "A non-empty skill name is required." }
        }
    }

    @Serializable
    public data class InstallResult(
        public val success: Boolean,
        public val skillName: String? = null,
        public val path: String? = null,
        public val error: String? = null,
    )
}

/**
 * Runtime MCP server configuration passed to `autohand.mcp.setServers`.
 */
@Serializable
public data class McpServerConfig(
    public val transport: String = "stdio",
    public val command: String? = null,
    public val args: List<String>? = null,
    public val url: String? = null,
    public val env: Map<String, String>? = null,
    public val headers: Map<String, String>? = null,
    public val autoConnect: Boolean? = null,
)

/**
 * MCP server, tool, and configuration discovery contracts (`autohand.mcp.*`).
 */
public object McpDiscovery {
    @Serializable
    public data class Server(
        public val name: String,
        public val status: String,
        public val toolCount: Int = 0,
    )

    @Serializable
    public data class ListServersResult(
        public val servers: List<Server> = emptyList(),
    )

    @Serializable
    public data class ListToolsParams(
        public val serverName: String? = null,
    ) {
        public companion object {
            public fun allServers(): ListToolsParams = ListToolsParams(null)
        }
    }

    @Serializable
    public data class ToolSummary(
        public val name: String,
        public val description: String,
        public val serverName: String,
    )

    @Serializable
    public data class ListToolsResult(
        public val tools: List<ToolSummary> = emptyList(),
    )

    @Serializable
    public enum class Transport(public val cliValue: String) {
        @SerialName("stdio") STDIO("stdio"),
        @SerialName("sse") SSE("sse"),
        @SerialName("http") HTTP("http"),
        @SerialName("sdk") SDK("sdk");
    }

    @Serializable
    public data class ServerConfig(
        public val name: String,
        public val transport: Transport,
        public val command: String? = null,
        public val args: List<String>? = null,
        public val url: String? = null,
        public val env: Map<String, String>? = null,
        public val headers: Map<String, String>? = null,
        public val autoConnect: Boolean? = null,
    )

    @Serializable
    public data class GetServerConfigsResult(
        public val configs: List<ServerConfig> = emptyList(),
    )
}

/**
 * VS Code-hosted MCP tool registration and invocation response contracts.
 */
public object VscodeMcpTools {
    @Serializable
    public data class InputSchema(
        public val type: String = "object",
        public val properties: Map<String, JsonElement> = emptyMap(),
        public val required: List<String>? = null,
    )

    @Serializable
    public data class ToolDescriptor(
        public val name: String,
        public val description: String,
        public val serverName: String,
        public val inputSchema: InputSchema? = null,
    )

    @Serializable
    public data class Params(
        public val tools: List<ToolDescriptor>,
    )

    @Serializable
    public data class Result(
        public val success: Boolean,
    )
}

public object McpInvocationResponse {
    @Serializable
    public data class Params(
        public val requestId: String,
        public val success: Boolean,
        public val result: String? = null,
        public val error: String? = null,
    )

    @Serializable
    public data class Result(
        public val success: Boolean,
    )
}

/**
 * Project skill learning and generation contracts (`autohand.learn.*`).
 */
public object Learn {
    @Serializable
    public data class RecommendParams(
        public val deep: Boolean? = null,
    ) {
        public companion object {
            public fun standard(): RecommendParams = RecommendParams(null)
            public fun deep(): RecommendParams = RecommendParams(true)
        }
    }

    @Serializable
    public data class AuditEntry(
        public val skill: String,
        public val status: String,
        public val reason: String,
    )

    @Serializable
    public data class Recommendation(
        public val slug: String,
        public val score: Double,
        public val reason: String,
    )

    @Serializable
    public data class RecommendResult(
        public val success: Boolean,
        public val projectSummary: String = "",
        public val audit: List<AuditEntry> = emptyList(),
        public val recommendations: List<Recommendation> = emptyList(),
        public val gapAnalysis: String? = null,
        public val error: String? = null,
    )

    @Serializable
    public data class UpdateEntry(
        public val name: String,
        public val status: String,
    )

    @Serializable
    public data class UpdateResult(
        public val success: Boolean,
        public val updated: Int = 0,
        public val unchanged: Int = 0,
        public val results: List<UpdateEntry> = emptyList(),
        public val error: String? = null,
    )

    @Serializable
    public enum class Scope(public val cliValue: String) {
        @SerialName("project") PROJECT("project"),
        @SerialName("user") USER("user");
    }

    @Serializable
    public data class GenerateParams(
        public val scope: Scope,
    )

    @Serializable
    public data class GenerateResult(
        public val success: Boolean,
        public val skillName: String? = null,
        public val skillPath: String? = null,
        public val error: String? = null,
    )
}

/**
 * Effective CLI tool registry contracts (`autohand.getToolsRegistry`).
 */
public object ToolsRegistry {
    @Serializable
    public data class Entry(
        public val name: String,
        public val description: String,
        public val requiresApproval: Boolean? = null,
        public val approvalMessage: String? = null,
        public val source: String,
        public val scope: String? = null,
        public val disabled: Boolean? = null,
        public val createdAt: String? = null,
        public val schemaVersion: Int? = null,
        public val handlerPreview: String? = null,
        public val reuseHint: String? = null,
        public val extensionId: String? = null,
        public val extensionVersion: String? = null,
    )

    @Serializable
    public data class Diagnostic(
        public val file: String,
        public val reason: String,
    )

    @Serializable
    public data class Result(
        public val tools: List<Entry> = emptyList(),
        public val diagnostics: List<Diagnostic> = emptyList(),
    )
}
