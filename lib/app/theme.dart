import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// Lilyflower's red & white / charcoal design system.
///
/// Two themes ship with the app:
///  * [RubyWhite]  – light mode: crimson accents on white / warm gray.
///  * [CharcoalCrimson] – dark mode: vibrant red on deep charcoal.
abstract final class LfColors {
  // Shared red family
  static const Color redPrimary = Color(0xFFD32F2F);
  static const Color redVibrant = Color(0xFFFF5252);
  static const Color redDeep = Color(0xFFB71C1C);
  static const Color redSoft = Color(0xFFFFCDD2);
  static const Color redVibrantSoft = Color(0xFF3A2525);

  // Neutrals
  static const Color whitePure = Color(0xFFFFFFFF);
  static const Color warmGray = Color(0xFFF8F9FA);
  static const Color slateDark = Color(0xFF1C1B1F);
  static const Color slateText = Color(0xFF49454F);
  static const Color charcoalDeep = Color(0xFF121212);
  static const Color charcoalSurface = Color(0xFF1E1E1E);
  static const Color iceWhite = Color(0xFFF5F5F5);
  static const Color grayTextDark = Color(0xFFBDBDBD);
}

/// Light theme: "Ruby White".
class RubyWhite extends ThemeData {
  RubyWhite()
      : super(
          useMaterial3: true,
          brightness: Brightness.light,
          scaffoldBackgroundColor: LfColors.warmGray,
          colorScheme: const ColorScheme.light(
            primary: LfColors.redPrimary,
            onPrimary: LfColors.whitePure,
            secondary: LfColors.redDeep,
            onSecondary: LfColors.whitePure,
            surface: LfColors.whitePure,
            onSurface: LfColors.slateDark,
            surfaceContainerHighest: LfColors.redSoft,
            error: LfColors.redDeep,
          ),
          appBarTheme: const AppBarTheme(
            backgroundColor: LfColors.whitePure,
            foregroundColor: LfColors.slateDark,
            elevation: 0,
            centerTitle: false,
            titleTextStyle: TextStyle(
              color: LfColors.slateDark,
              fontSize: 20,
              fontWeight: FontWeight.w700,
              letterSpacing: -0.3,
            ),
            systemOverlayStyle: SystemUiOverlayStyle.dark,
          ),
          cardTheme: CardThemeData(
            color: LfColors.whitePure,
            elevation: 0,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(14),
              side: const BorderSide(color: Color(0xFFE5E1E5)),
            ),
          ),
          floatingActionButtonTheme: const FloatingActionButtonThemeData(
            backgroundColor: LfColors.redPrimary,
            foregroundColor: LfColors.whitePure,
          ),
          chipTheme:
              ChipThemeData(
                backgroundColor: LfColors.whitePure,
                selectedColor: LfColors.redPrimary,
                side: const BorderSide(color: Color(0xFFE0B4B4)),
                labelStyle: const TextStyle(color: LfColors.slateDark),
                secondaryLabelStyle: const TextStyle(color: LfColors.whitePure),
              ).copyWith(
                shape:
                    RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(20),
                    ),
              ),
          bottomNavigationBarTheme: const BottomNavigationBarThemeData(
            backgroundColor: LfColors.whitePure,
            selectedItemColor: LfColors.redPrimary,
            unselectedItemColor: LfColors.slateText,
            type: BottomNavigationBarType.fixed,
          ),
          elevatedButtonTheme: ElevatedButtonThemeData(
            style: ElevatedButton.styleFrom(
              backgroundColor: LfColors.redPrimary,
              foregroundColor: LfColors.whitePure,
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
              minimumSize: const Size(64, 44),
            ),
          ),
        );
}

/// Dark theme: "Charcoal Crimson".
class CharcoalCrimson extends ThemeData {
  CharcoalCrimson()
      : super(
          useMaterial3: true,
          brightness: Brightness.dark,
          scaffoldBackgroundColor: LfColors.charcoalDeep,
          colorScheme: const ColorScheme.dark(
            primary: LfColors.redVibrant,
            onPrimary: LfColors.charcoalDeep,
            secondary: LfColors.redVibrantSoft,
            onSecondary: LfColors.iceWhite,
            surface: LfColors.charcoalSurface,
            onSurface: LfColors.iceWhite,
            surfaceContainerHighest: LfColors.redVibrantSoft,
            error: LfColors.redVibrant,
          ),
          appBarTheme: const AppBarTheme(
            backgroundColor: LfColors.charcoalSurface,
            foregroundColor: LfColors.iceWhite,
            elevation: 0,
            centerTitle: false,
            titleTextStyle: TextStyle(
              color: LfColors.iceWhite,
              fontSize: 20,
              fontWeight: FontWeight.w700,
              letterSpacing: -0.3,
            ),
            systemOverlayStyle: SystemUiOverlayStyle.light,
          ),
          cardTheme: CardThemeData(
            color: LfColors.charcoalSurface,
            elevation: 0,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(14),
              side: const BorderSide(color: Color(0xFF333333)),
            ),
          ),
          floatingActionButtonTheme: const FloatingActionButtonThemeData(
            backgroundColor: LfColors.redVibrant,
            foregroundColor: LfColors.charcoalDeep,
          ),
          chipTheme:
              ChipThemeData(
                backgroundColor: LfColors.charcoalSurface,
                selectedColor: LfColors.redVibrant,
                side: const BorderSide(color: Color(0xFF5C2A2A)),
                labelStyle: const TextStyle(color: LfColors.iceWhite),
                secondaryLabelStyle: const TextStyle(color: LfColors.charcoalDeep),
              ).copyWith(
                shape:
                    RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(20),
                    ),
              ),
          bottomNavigationBarTheme: const BottomNavigationBarThemeData(
            backgroundColor: LfColors.charcoalSurface,
            selectedItemColor: LfColors.redVibrant,
            unselectedItemColor: LfColors.grayTextDark,
            type: BottomNavigationBarType.fixed,
          ),
          elevatedButtonTheme: ElevatedButtonThemeData(
            style: ElevatedButton.styleFrom(
              backgroundColor: LfColors.redVibrant,
              foregroundColor: LfColors.charcoalDeep,
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
              minimumSize: const Size(64, 44),
            ),
          ),
        );
}
