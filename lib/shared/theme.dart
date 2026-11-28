import 'package:flutter/material.dart';

ThemeData buildLightTheme({ColorScheme? dynamicScheme}) {
  final base = dynamicScheme != null
      ? ThemeData(useMaterial3: true, colorScheme: dynamicScheme)
      : ThemeData(
          useMaterial3: true,
          colorSchemeSeed: const Color(0xFF4F46E5),
          brightness: Brightness.light,
        );
  final cs = base.colorScheme;
  return base.copyWith(
    appBarTheme: base.appBarTheme.copyWith(centerTitle: false, surfaceTintColor: Colors.transparent),
    dividerTheme: DividerThemeData(color: cs.outlineVariant.withOpacity(0.5), thickness: 1),
    cardTheme: base.cardTheme.copyWith(
      elevation: 0,
      surfaceTintColor: Colors.transparent,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: cs.outlineVariant.withOpacity(0.5)),
      ),
    ),
    inputDecorationTheme: base.inputDecorationTheme.copyWith(
      border: OutlineInputBorder(borderSide: BorderSide(color: cs.outline)),
      enabledBorder: OutlineInputBorder(borderSide: BorderSide(color: cs.outlineVariant.withOpacity(0.6))),
      focusedBorder: OutlineInputBorder(borderSide: BorderSide(color: cs.primary, width: 2)),
    ),
  );
}

ThemeData buildDarkTheme({ColorScheme? dynamicScheme}) {
  final scheme = (dynamicScheme ?? ColorScheme.fromSeed(
    seedColor: const Color(0xFF4F46E5), brightness: Brightness.dark,
  )).copyWith(
    surface: Colors.black, surfaceDim: Colors.black,
    surfaceBright: const Color(0xFF242424),
    surfaceContainerLowest: Colors.black,
    surfaceContainerLow: const Color(0xFF0A0A0A),
    surfaceContainer: const Color(0xFF121212),
    surfaceContainerHigh: const Color(0xFF1A1A1A),
    surfaceContainerHighest: const Color(0xFF242424),
  );
  final base = ThemeData(useMaterial3: true, colorScheme: scheme);
  final cs = base.colorScheme;
  return base.copyWith(
    scaffoldBackgroundColor: Colors.black,
    canvasColor: Colors.black,
    navigationBarTheme: const NavigationBarThemeData(backgroundColor: Colors.black, surfaceTintColor: Colors.transparent),
    appBarTheme: base.appBarTheme.copyWith(centerTitle: false, surfaceTintColor: Colors.transparent),
    dividerTheme: DividerThemeData(color: cs.outlineVariant.withOpacity(0.5), thickness: 1),
    cardTheme: base.cardTheme.copyWith(
      elevation: 0,
      surfaceTintColor: Colors.transparent,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: cs.outlineVariant.withOpacity(0.5)),
      ),
    ),
    inputDecorationTheme: base.inputDecorationTheme.copyWith(
      border: OutlineInputBorder(borderSide: BorderSide(color: cs.outline)),
      enabledBorder: OutlineInputBorder(borderSide: BorderSide(color: cs.outlineVariant.withOpacity(0.6))),
      focusedBorder: OutlineInputBorder(borderSide: BorderSide(color: cs.primary, width: 2)),
    ),
  );
}
