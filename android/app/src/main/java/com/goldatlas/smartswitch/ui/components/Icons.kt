package com.goldatlas.smartswitch.ui.components

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.DoorFront
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.Garage
import androidx.compose.material.icons.rounded.Grass
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Shower
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbIncandescent
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Window
import androidx.compose.ui.graphics.vector.ImageVector
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.data.SceneIcon
import com.goldatlas.smartswitch.data.SwitchIcon

val SwitchIcon.image: ImageVector
    get() = when (this) {
        SwitchIcon.LIGHT -> Icons.Rounded.Lightbulb
        SwitchIcon.CEILING_LIGHT -> Icons.Rounded.WbIncandescent
        SwitchIcon.LAMP -> Icons.Rounded.Highlight
        SwitchIcon.FAN -> Icons.Rounded.Air
        SwitchIcon.AIR_CONDITIONER -> Icons.Rounded.AcUnit
        SwitchIcon.HEATER -> Icons.Rounded.LocalFireDepartment
        SwitchIcon.TV -> Icons.Rounded.Tv
        SwitchIcon.OUTLET -> Icons.Rounded.Power
        SwitchIcon.WATER_HEATER -> Icons.Rounded.Shower
        SwitchIcon.PUMP -> Icons.Rounded.WaterDrop
        SwitchIcon.GARDEN -> Icons.Rounded.Grass
        SwitchIcon.GARAGE -> Icons.Rounded.Garage
        SwitchIcon.DOOR -> Icons.Rounded.DoorFront
        SwitchIcon.SPEAKER -> Icons.Rounded.Speaker
        SwitchIcon.KITCHEN -> Icons.Rounded.Kitchen
        SwitchIcon.WINDOW -> Icons.Rounded.Window
    }

val SwitchIcon.label: Int
    @StringRes get() = when (this) {
        SwitchIcon.LIGHT -> R.string.icon_light
        SwitchIcon.CEILING_LIGHT -> R.string.icon_ceiling_light
        SwitchIcon.LAMP -> R.string.icon_lamp
        SwitchIcon.FAN -> R.string.icon_fan
        SwitchIcon.AIR_CONDITIONER -> R.string.icon_air_conditioner
        SwitchIcon.HEATER -> R.string.icon_heater
        SwitchIcon.TV -> R.string.icon_tv
        SwitchIcon.OUTLET -> R.string.icon_outlet
        SwitchIcon.WATER_HEATER -> R.string.icon_water_heater
        SwitchIcon.PUMP -> R.string.icon_pump
        SwitchIcon.GARDEN -> R.string.icon_garden
        SwitchIcon.GARAGE -> R.string.icon_garage
        SwitchIcon.DOOR -> R.string.icon_door
        SwitchIcon.SPEAKER -> R.string.icon_speaker
        SwitchIcon.KITCHEN -> R.string.icon_kitchen
        SwitchIcon.WINDOW -> R.string.icon_window
    }

val SceneIcon.image: ImageVector
    get() = when (this) {
        SceneIcon.MORNING -> Icons.Rounded.WbSunny
        SceneIcon.NIGHT -> Icons.Rounded.Bedtime
        SceneIcon.RELAX -> Icons.Rounded.Spa
        SceneIcon.FOCUS -> Icons.Rounded.CenterFocusStrong
        SceneIcon.MOVIE -> Icons.Rounded.Movie
        SceneIcon.DINNER -> Icons.Rounded.Restaurant
        SceneIcon.PARTY -> Icons.Rounded.Celebration
        SceneIcon.AWAY -> Icons.Rounded.FlightTakeoff
        SceneIcon.SPARKLE -> Icons.Rounded.AutoAwesome
    }

/** Scenes offered on the home screen until the user has made their own. */
val SuggestedScenes = listOf(
    SceneIcon.MORNING to R.string.scene_morning,
    SceneIcon.NIGHT to R.string.scene_night,
    SceneIcon.RELAX to R.string.scene_relax,
    SceneIcon.FOCUS to R.string.scene_focus,
)
