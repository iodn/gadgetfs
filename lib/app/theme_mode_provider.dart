import 'package:flutter/material.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:shared_preferences/shared_preferences.dart';

const String _kThemeModePrefKey = 'app_theme_mode'; // system | light | dark

final themeModeProvider = StateNotifierProvider<ThemeModeController, ThemeMode>(
  (ref) {
    return ThemeModeController();
  },
);

class ThemeModeController extends StateNotifier<ThemeMode> {
  bool _modified = false;
  ThemeModeController() : super(ThemeMode.system) {
    _load();
  }

  Future<void> _load() async {
    try {
      final sp = await SharedPreferences.getInstance();
      final raw = sp.getString(_kThemeModePrefKey);
      if (mounted && !_modified) state = _parse(raw);
    } catch (_) {}
  }

  Future<void> setThemeMode(ThemeMode mode) async {
    _modified = true;
    final previous = state;
    state = mode;
    try {
      final sp = await SharedPreferences.getInstance();
      if (!await sp.setString(_kThemeModePrefKey, _serialize(mode))) {
        throw StateError('Could not save appearance.');
      }
    } catch (_) {
      if (mounted) state = previous;
      rethrow;
    }
  }

  ThemeMode _parse(String? raw) {
    switch ((raw ?? '').toLowerCase()) {
      case 'light':
        return ThemeMode.light;
      case 'dark':
        return ThemeMode.dark;
      case 'system':
      default:
        return ThemeMode.system;
    }
  }

  String _serialize(ThemeMode mode) {
    switch (mode) {
      case ThemeMode.light:
        return 'light';
      case ThemeMode.dark:
        return 'dark';
      case ThemeMode.system:
        return 'system';
    }
  }
}
