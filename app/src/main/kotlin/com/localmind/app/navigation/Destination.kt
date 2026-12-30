package com.localmind.app.navigation

import androidx.annotation.DrawableRes
import com.localmind.app.R

/**
 * Top-level workstation destinations mapped 1:1 to LocalMind's 5 areas.
 * Projects (Workspace Explorer), Micro Runtime Console, and API Providers are
 * first-class sub-routes reachable in one tap.
 */
enum class Destination(
    val route: String,
    val label: String,
    @DrawableRes val iconRes: Int,
) {
    Chat("chat", "Chat", R.drawable.ic_lm_chat),
    Models("models", "Models", R.drawable.ic_lm_models),
    Tools("tools", "Tools", R.drawable.ic_lm_tools),
    Activity("activity", "Activity", R.drawable.ic_lm_activity),
    Settings("settings", "Settings", R.drawable.ic_lm_settings),
}
