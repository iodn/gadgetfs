import 'dart:io' show Platform;
import 'package:flutter_riverpod/legacy.dart';
import 'package:shared_preferences/shared_preferences.dart';

const String _kDynamicColorsPrefKey = 'use_dynamic_colors_v1';

final dynamicColorsProvider =
    StateNotifierProvider<DynamicColorsController, bool>((ref) {
      return DynamicColorsController();
    });

class DynamicColorsController extends StateNotifier<bool> {
  bool _modified = false;
  DynamicColorsController() : super(_defaultEnabled) {
    _load();
  }

  static bool get _defaultEnabled => Platform.isAndroid;

  Future<void> _load() async {
    try {
      final sp = await SharedPreferences.getInstance();
      final v = sp.getBool(_kDynamicColorsPrefKey);
      if (mounted && !_modified) state = v ?? _defaultEnabled;
    } catch (_) {}
  }

  Future<void> setEnabled(bool enabled) async {
    _modified = true;
    final previous = state;
    state = enabled;
    try {
      final sp = await SharedPreferences.getInstance();
      if (!await sp.setBool(_kDynamicColorsPrefKey, enabled)) {
        throw StateError('Could not save system colors.');
      }
    } catch (_) {
      if (mounted) state = previous;
      rethrow;
    }
  }
}
