import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:package_info_plus/package_info_plus.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:GadgetFS/app/router.dart';
import 'package:GadgetFS/core/backend/providers.dart';
import 'package:GadgetFS/core/storage/providers.dart';
import 'package:GadgetFS/features/dashboard/dashboard_screen.dart';
import 'package:GadgetFS/features/settings/settings_screen.dart';
import 'package:GadgetFS/features/settings/about_screen.dart';
import 'package:GadgetFS/features/settings/app_updates_screen.dart';
import 'support/fakes.dart';

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    PackageInfo.setMockInitialValues(
      appName: 'GadgetFS',
      packageName: 'org.kaijinlab.gadgetfs',
      version: '1.0.2',
      buildNumber: '2',
      buildSignature: 'test',
    );
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          appUpdatesChannel,
          (call) async =>
              call.method == 'settings' ? {'installed': '1.0.2+2'} : null,
        );
  });
  tearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(appUpdatesChannel, null),
  );

  for (final destination in ['About GadgetFS', 'App updates']) {
    testWidgets('$destination uses router navigation and can leave settings', (
      tester,
    ) async {
      final container = ProviderContainer(
        overrides: [
          gadgetBackendProvider.overrideWithValue(FakeBackend()),
          profileStoreProvider.overrideWithValue(MemoryProfileStore([])),
        ],
      );
      final router = container.read(appRouterProvider);
      addTearDown(() {
        router.dispose();
        container.dispose();
      });
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: MaterialApp.router(routerConfig: router),
        ),
      );
      router.go('/settings');
      await tester.pumpAndSettle();
      await tester.tap(find.text(destination));
      await tester.pumpAndSettle();
      expect(
        router.state.uri.path,
        destination == 'App updates' ? '/settings/updates' : '/settings/about',
      );
      if (destination == 'About GadgetFS') {
        await tester.tap(find.text('Open-source licenses'));
        await tester.pumpAndSettle();
        expect(router.state.uri.path, '/settings/about/licenses');
      }
      router.go('/');
      await tester.pumpAndSettle();
      expect(find.byType(DashboardScreen), findsOneWidget);
      expect(find.byType(AboutScreen), findsNothing);
      expect(find.byType(AppUpdatesScreen), findsNothing);
      expect(find.byType(LicensePage), findsNothing);
      expect(router.canPop(), isFalse);
      router.go('/settings');
      await tester.pumpAndSettle();
      expect(find.byType(SettingsScreen), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
}
