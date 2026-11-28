import 'dart:async';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:GadgetFS/app/theme_mode_provider.dart';
import 'package:GadgetFS/app/dynamic_color_provider.dart';
import 'package:GadgetFS/core/backend/gadget_backend.dart';
import 'package:GadgetFS/core/models/gadget_profile.dart';
import 'package:GadgetFS/core/storage/profile_store.dart';
import 'package:GadgetFS/core/storage/providers.dart';
import 'support/fakes.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() => SharedPreferences.setMockInitialValues({}));

  test(
    'structured native logs preserve severity, tags, and bracketed messages',
    () {
      final record = LogLine.fromEvent({
        'ts': '2026-11-27T20:00:00.123+09:00',
        'tag': 'root/err',
        'level': 'E',
        'message': 'failure [25] with [brackets]',
      });
      expect(record.level, 'E');
      expect(record.tag, 'root/err');
      expect(record.message, 'failure [25] with [brackets]');
      expect(record.ts, DateTime.parse('2026-11-27T11:00:00.123Z').toLocal());
    },
  );

  test('profile defaults preserve IDs and keyboard layouts round trip', () {
    expect(GadgetProfile.defaults(id: 'stable-id').id, 'stable-id');
    final original = keyboardProfile();
    final loaded = GadgetProfile.decodeList(
      GadgetProfile.encodeList([original]),
    ).single;
    expect(loaded.keyboardLayout, 12);
    expect(loaded.copyWith(name: 'Renamed').keyboardLayout, 12);
    final old = Map<String, dynamic>.from(original.toJson())
      ..remove('keyboardLayout');
    expect(GadgetProfile.fromJson(old).keyboardLayout, 0);
    old['keyboardLayout'] = 999;
    expect(GadgetProfile.fromJson(old).keyboardLayout, 0);
    expect(
      () => GadgetProfile.decodeList(
        GadgetProfile.encodeList([original, original]),
      ),
      throwsFormatException,
    );
    old['roleType'] = 'not a device';
    expect(() => GadgetProfile.fromJson(old), throwsFormatException);
  });

  test('concurrent profile updates do not lose an edit', () async {
    final done = Completer<void>();
    final store = MemoryProfileStore([])..saveGate = done.future;
    final container = ProviderContainer(
      overrides: [profileStoreProvider.overrideWithValue(store)],
    );
    addTearDown(container.dispose);
    await container.read(profilesProvider.future);
    final controller = container.read(profilesProvider.notifier);
    final first = controller.upsert(keyboardProfile());
    final second = controller.upsert(
      keyboardProfile().copyWith(id: 'another', name: 'Other'),
    );
    done.complete();
    await Future.wait([first, second]);
    expect(
      store.profiles.map((p) => p.id),
      containsAll(['keyboard-fixture', 'another']),
    );
    expect(container.read(profilesProvider).value!.length, 2);
  });

  test(
    'failed profile persistence does not publish a false saved state',
    () async {
      final profile = keyboardProfile();
      final store = MemoryProfileStore([profile])..failSave = true;
      final container = ProviderContainer(
        overrides: [profileStoreProvider.overrideWithValue(store)],
      );
      addTearDown(container.dispose);
      await container.read(profilesProvider.future);
      final controller = container.read(profilesProvider.notifier);
      await expectLater(controller.delete(profile.id), throwsStateError);
      expect(container.read(profilesProvider).value!.single.id, profile.id);
      store.failSave = false;
      await controller.delete(profile.id);
      expect(container.read(profilesProvider).value, isEmpty);
    },
  );

  test('profile save is atomic when staging the replacement fails', () async {
    final directory = await Directory.systemTemp.createTemp(
      'gadgetfs-profiles-',
    );
    addTearDown(() => directory.delete(recursive: true));
    const pathChannel = MethodChannel('plugins.flutter.io/path_provider');
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(pathChannel, (_) async => directory.path);
    addTearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(pathChannel, null),
    );
    final store = ProfileStore();
    final profile = keyboardProfile();
    await store.saveProfiles([profile]);
    final original = await File(
      '${directory.path}/profiles.json',
    ).readAsString();
    await Directory('${directory.path}/profiles.json.tmp').create();
    await expectLater(
      store.saveProfiles([]),
      throwsA(isA<FileSystemException>()),
    );
    expect(
      await File('${directory.path}/profiles.json').readAsString(),
      original,
    );
  });

  test('late preference loads do not overwrite explicit selections', () async {
    SharedPreferences.setMockInitialValues({
      'app_theme_mode': 'dark',
      'use_dynamic_colors_v1': false,
      'selectedProfileId': 'old',
    });
    final theme = ThemeModeController();
    final colors = DynamicColorsController();
    addTearDown(theme.dispose);
    addTearDown(colors.dispose);
    await Future.wait([
      theme.setThemeMode(ThemeMode.light),
      colors.setEnabled(true),
    ]);
    await Future<void>.delayed(Duration.zero);
    expect(theme.state, ThemeMode.light);
    expect(colors.state, isTrue);
    final container = ProviderContainer();
    addTearDown(container.dispose);
    final selection = container.read(selectedProfileIdProvider.notifier);
    await selection.setSelected('new');
    await selection.ready;
    expect(container.read(selectedProfileIdProvider), 'new');
  });

  test(
    'text and named-key platform calls remain separate and preserve exact text',
    () async {
      const channel = MethodChannel('org.kaijinlab.gadgetfs/gadget');
      final calls = <MethodCall>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
            calls.add(call);
            return null;
          });
      addTearDown(
        () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null),
      );
      final backend = MethodChannelGadgetBackend();
      const literal = ' ENTER | "test"\n';
      await backend.testKeyboardText(literal, layout: 12);
      await backend.testKeyboardKey('ENTER');
      await backend.clearBootProfile(profileId: 'this-profile');
      expect(calls[0].method, 'testKeyboardText');
      expect(calls[0].arguments, {'text': literal, 'layout': 12});
      expect(calls[1].method, 'testKeyboardKey');
      expect(calls[2].arguments, {'profileId': 'this-profile'});
    },
  );
}
