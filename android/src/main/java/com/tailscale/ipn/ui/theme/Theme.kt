// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

@Composable
fun AppTheme(useDarkTheme: Boolean = isSystemInDarkTheme(), content: @Composable() () -> Unit) {
  val colors =
      if (useDarkTheme) {
        DarkColors
      } else {
        LightColors
      }

  val typography =
      Typography(
          titleLarge = MaterialTheme.typography.titleLarge.copy(fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
          // titleMedium is styled to be slightly larger than bodyMedium for emphasis
          titleMedium =
              MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 26.sp),
          // bodyMedium is styled to use same line height as titleMedium to ensure even vertical
          // margins in list items.
          bodyMedium = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, lineHeight = 22.sp),
      )

  val activity = LocalActivity.current as? ComponentActivity

  SideEffect {
    activity?.enableEdgeToEdge(
        statusBarStyle =
            SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ) {
              useDarkTheme
            },
        navigationBarStyle = SystemBarStyle.auto(
            android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT,
        ) { useDarkTheme },
    )
  }

  val shapes = Shapes(
      extraSmall = RoundedCornerShape(8.dp),
      small = RoundedCornerShape(12.dp),
      medium = RoundedCornerShape(16.dp),
      large = RoundedCornerShape(22.dp),
      extraLarge = RoundedCornerShape(28.dp),
  )
  MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
}

internal val LightColors =
    lightColorScheme(
        secondary = Color(0xFF475D00),
        tertiary = Color(0xFF494949),
        primary = Color(0xFF475D00),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE6E6E6),
        onPrimaryContainer = Color(0xFF475D00),
        error = Color(0xFFB22C30),
        onError = Color.White,
        errorContainer = Color(0xFFFCEAEA),
        onErrorContainer = Color(0xFF992126),
        surfaceDim = Color(0xFFF0F0F0),
        surface = Color.White,
        background = Color.White,
        surfaceBright = Color.White,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF2F2F2),
        surfaceContainer = Color(0xFFF5F5F5),
        surfaceContainerHigh = Color(0xFFE8E8E8),
        surfaceContainerHighest = Color(0xFFDEDEDE),
        surfaceVariant = Color(0xFFF1F1F1),
        onSurface = Color(0xFF171717),
        onSurfaceVariant = Color(0xFF505050),
        outline = Color(0xFF737373),
        outlineVariant = Color(0xFFDADADA),
        inverseSurface = Color(0xFF202020),
        inverseOnSurface = Color.White,
        scrim = Color(0xAA000000),
    )

internal val DarkColors =
    darkColorScheme(
        secondary = Color(0xFFC7FF33),
        tertiary = Color(0xFFD6D6D6),
        primary = Color(0xFFC7FF33),
        onPrimary = Color(0xFF090909),
        primaryContainer = Color(0xFF2A2A2A),
        onPrimaryContainer = Color(0xFFC7FF33),
        error = Color(0xFFFF8D88),
        onError = Color(0xFF250000),
        errorContainer = Color(0xFF3F2222),
        onErrorContainer = Color(0xFFFFB4AD),
        surfaceDim = Color(0xFF080808),
        surface = Color(0xFF111111),
        background = Color.Black,
        surfaceBright = Color(0xFF303030),
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF151515),
        surfaceContainer = Color(0xFF101010),
        surfaceContainerHigh = Color(0xFF1E1E1E),
        surfaceContainerHighest = Color(0xFF272727),
        surfaceVariant = Color(0xFF151515),
        onSurface = Color(0xFFF3F3F3),
        onSurfaceVariant = Color(0xFFA7A7A7),
        outline = Color(0xFF898989),
        outlineVariant = Color(0xFF292929),
        inverseSurface = Color(0xFFEDEDED),
        inverseOnSurface = Color(0xFF101010),
        scrim = Color(0xAA000000),
    )

private val ColorScheme.isDarkPalette: Boolean get() = background.luminance() < .5f

// Shared semantic accents for login, account, exit, permission and settings screens.
val ColorScheme.warning: Color get() = if(isDarkPalette) Color(0xFFFFCA83) else Color(0xFF805000)
val ColorScheme.onWarning: Color get() = if(isDarkPalette) Color(0xFF211200) else Color.White
val ColorScheme.warningContainer: Color get() = if(isDarkPalette) Color(0xFF332616) else Color(0xFFFFF1D8)
val ColorScheme.onWarningContainer: Color get() = warning
val ColorScheme.success: Color get() = secondary
val ColorScheme.onSuccess: Color get() = onPrimary
val ColorScheme.successContainer: Color get() = if(isDarkPalette) Color(0xFF202808) else Color(0xFFF2F5E4)
val ColorScheme.onSuccessContainer: Color get() = secondary
val ColorScheme.on: Color get() = secondary
val ColorScheme.off: Color get() = if(isDarkPalette) Color(0xFF444444) else Color(0xFFD9D9D9)
val ColorScheme.link: Color get() = onPrimaryContainer
val ColorScheme.customError: Color get() = errorContainer
val ColorScheme.customErrorContainer: Color get() = Color(0xFF572020)

/**
 * Main color scheme for list items, uses onPrimaryContainer color for leading and trailing icons.
 */
val ColorScheme.listItem: ListItemColors
  @Composable
  get() {
    val default = ListItemDefaults.colors()
    return ListItemColors(
        containerColor = MaterialTheme.colorScheme.background,
        headlineColor = MaterialTheme.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        overlineColor = default.overlineColor,
        supportingTextColor = default.supportingTextColor,
        trailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        disabledHeadlineColor = default.disabledHeadlineColor,
        disabledLeadingIconColor = default.disabledLeadingIconColor,
        disabledTrailingIconColor = default.disabledTrailingIconColor,
    )
  }

/** Like listItem, but with the overline content using the onSurface color. */
val ColorScheme.titledListItem: ListItemColors
  @Composable
  get() {
    val default = listItem
    return ListItemColors(
        containerColor = default.containerColor,
        headlineColor = default.headlineColor,
        leadingIconColor = default.leadingIconColor,
        overlineColor = MaterialTheme.colorScheme.onSurface,
        supportingTextColor = default.supportingTextColor,
        trailingIconColor = default.trailingIconColor,
        disabledHeadlineColor = default.disabledHeadlineColor,
        disabledLeadingIconColor = default.disabledLeadingIconColor,
        disabledTrailingIconColor = default.disabledTrailingIconColor,
    )
  }

/** Color scheme for disabled list items. */
val ColorScheme.disabledListItem: ListItemColors
  @Composable
  get() {
    val default = ListItemDefaults.colors()
    return ListItemColors(
        containerColor = default.containerColor,
        headlineColor = MaterialTheme.colorScheme.disabled,
        leadingIconColor = default.leadingIconColor,
        overlineColor = default.overlineColor,
        supportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        trailingIconColor = default.trailingIconColor,
        disabledHeadlineColor = default.disabledHeadlineColor,
        disabledLeadingIconColor = default.disabledLeadingIconColor,
        disabledTrailingIconColor = default.disabledTrailingIconColor,
    )
  }

/** Color scheme for list items that should be styled as a surface container. */
val ColorScheme.surfaceContainerListItem: ListItemColors
  @Composable
  get() {
    val default = ListItemDefaults.colors()
    return ListItemColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        headlineColor = MaterialTheme.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.colorScheme.onSurface,
        overlineColor = MaterialTheme.colorScheme.onSurfaceVariant,
        supportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        trailingIconColor = MaterialTheme.colorScheme.onSurface,
        disabledHeadlineColor = default.disabledHeadlineColor,
        disabledLeadingIconColor = default.disabledLeadingIconColor,
        disabledTrailingIconColor = default.disabledTrailingIconColor,
    )
  }

/** Color scheme for list items that should be styled as a primary item. */
val ColorScheme.primaryListItem: ListItemColors
  @Composable
  get() {
    val default = ListItemDefaults.colors()
    return ListItemColors(
        containerColor = MaterialTheme.colorScheme.primary,
        headlineColor = MaterialTheme.colorScheme.onPrimary,
        leadingIconColor = MaterialTheme.colorScheme.onPrimary,
        overlineColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f),
        supportingTextColor = MaterialTheme.colorScheme.onPrimary,
        trailingIconColor = MaterialTheme.colorScheme.onPrimary,
        disabledHeadlineColor = default.disabledHeadlineColor,
        disabledLeadingIconColor = default.disabledLeadingIconColor,
        disabledTrailingIconColor = default.disabledTrailingIconColor,
    )
  }

/** Color scheme for list items that should be styled as a warning item. */
val ColorScheme.warningListItem: ListItemColors
  @Composable
  get() {
    val d = ListItemDefaults.colors()
    return ListItemColors(warningContainer,onWarningContainer,onWarningContainer,onWarningContainer,
        onWarningContainer,onWarningContainer,d.disabledHeadlineColor,d.disabledLeadingIconColor,d.disabledTrailingIconColor)
  }

/** Error content must use the error foreground, not the primary button's black text. */
val ColorScheme.errorListItem: ListItemColors
  @Composable
  get() {
    val d=ListItemDefaults.colors()
    return ListItemColors(errorContainer,onErrorContainer,onErrorContainer,onErrorContainer,
        onErrorContainer,onErrorContainer,d.disabledHeadlineColor,d.disabledLeadingIconColor,d.disabledTrailingIconColor)
  }

/** Main color scheme for top app bar, styles it as a surface container. */
val ColorScheme.topAppBar: TopAppBarColors
  @Composable
  get() =
      TopAppBarDefaults.topAppBarColors()
          .copy(
              containerColor = MaterialTheme.colorScheme.background,
              navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
              titleContentColor = MaterialTheme.colorScheme.onSurface,
          )

val ColorScheme.secondaryButton: ButtonColors
  @Composable get() = ButtonDefaults.buttonColors(containerColor=surfaceContainerHigh, contentColor=onSurface)

val ColorScheme.errorButton: ButtonColors
  @Composable get() = ButtonDefaults.buttonColors(containerColor=errorContainer, contentColor=onErrorContainer)

val ColorScheme.warningButton: ButtonColors
  @Composable get() = ButtonDefaults.buttonColors(containerColor=warningContainer, contentColor=onWarningContainer)

val ColorScheme.defaultTextColor: Color get() = onSurface

val ColorScheme.logoBackground: Color
  @Composable
  get() =
      if (isSystemInDarkTheme()) {
        Color(0xFFFFFFFF) // white
      } else {
        Color(0xFF1F1E1E)
      }

val ColorScheme.standaloneLogoDotEnabled: Color
  @Composable
  get() =
      if (isSystemInDarkTheme()) {
        Color(0xFFFFFFFF)
      } else {
        Color(0xFF000000)
      }

val ColorScheme.standaloneLogoDotDisabled: Color
  @Composable
  get() =
      if (isSystemInDarkTheme()) {
        Color(0x66FFFFFF)
      } else {
        Color(0x661F1E1E)
      }

val ColorScheme.onBackgroundLogoDotEnabled: Color
  @Composable
  get() =
      if (isSystemInDarkTheme()) {
        Color(0xFF141414)
      } else {
        Color(0xFFFFFFFF)
      }

val ColorScheme.onBackgroundLogoDotDisabled: Color
  @Composable
  get() =
      if (isSystemInDarkTheme()) {
        Color(0x66141414)
      } else {
        Color(0x66FFFFFF)
      }

val ColorScheme.exitNodeToggleButton: ButtonColors
  @Composable get() = ButtonDefaults.buttonColors(containerColor=surfaceContainerHigh,contentColor=onSurface)

val ColorScheme.disabled: Color get() = onSurfaceVariant.copy(alpha=.65f)

val ColorScheme.searchBarColors: TextFieldColors
  @Composable
  get() {
    return OutlinedTextFieldDefaults.colors(
        focusedLeadingIconColor = MaterialTheme.colorScheme.onSurface,
        unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurface,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        focusedBorderColor = Color.Transparent,
        unfocusedBorderColor = Color.Transparent,
    )
  }

val TextStyle.short: TextStyle
  get() = copy(lineHeight = 20.sp)

val Typography.minTextSize: TextUnit
  get() = 10.sp
