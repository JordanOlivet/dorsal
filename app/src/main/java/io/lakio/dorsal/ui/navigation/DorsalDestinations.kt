package io.lakio.dorsal.ui.navigation

// The destinations the NavHost names (docs/SPEC.md "Screens"). The arguments arrive with the screen
// that reads them; the builders follow their first caller.

/** The routes of the navigation graph, as strings the NavHost and its back stack hold. */
object DorsalDestinations {
    const val WELCOME = "welcome"
    const val DASHBOARD = "dashboard"
    const val PROJECT = "project/{projectId}"
    const val CONVERSATION = "conversation/{sessionId}"
    const val APPROVALS = "approvals"
    const val NEW_AGENT = "newAgent?projectId={projectId}"
    const val CHANGES = "changes/{worktreeId}"
    const val ADD_PROJECT = "addProject"
    const val SETTINGS = "settings"

    fun project(projectId: String): String = "project/$projectId"

    fun conversation(sessionId: String): String = "conversation/$sessionId"

    fun changes(worktreeId: String): String = "changes/$worktreeId"

    fun newAgent(projectId: String): String = "newAgent?projectId=$projectId"
}
