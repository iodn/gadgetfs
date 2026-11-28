import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:GadgetFS/shared/theme.dart';

void main() {
  test('dark backgrounds stay black with either default or dynamic accents', () {
    final dynamic = ColorScheme.fromSeed(seedColor: Colors.green, brightness: Brightness.dark);
    for (final theme in [buildDarkTheme(), buildDarkTheme(dynamicScheme: dynamic)]) {
      expect(theme.scaffoldBackgroundColor, Colors.black);
      expect(theme.canvasColor, Colors.black);
      expect(theme.colorScheme.surface, Colors.black);
      expect(theme.navigationBarTheme.backgroundColor, Colors.black);
      expect(theme.appBarTheme.surfaceTintColor, Colors.transparent);
    }
    expect(buildDarkTheme(dynamicScheme: dynamic).colorScheme.primary, dynamic.primary);
    expect(buildLightTheme().brightness, Brightness.light);
  });
}
