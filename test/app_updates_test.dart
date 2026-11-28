import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:GadgetFS/core/backend/providers.dart';
import 'package:GadgetFS/core/models/gadget_status.dart';
import 'package:GadgetFS/features/settings/app_updates_screen.dart';
import 'package:GadgetFS/features/settings/update_navigation.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  late bool fail;
  late bool installable;
  late bool permission;
  late List<Object?> installs;

  setUp(() {
    fail = false;
    installable = true;
    permission = false;
    installs = [];
    messenger.setMockMethodCallHandler(appUpdatesChannel, (call) async {
      switch (call.method) {
        case 'settings':
          return {
            'installed': '1.0.2+2',
            'enabled': true,
            'notificationsAllowed': false,
          };
        case 'check':
          if (fail) {
            throw PlatformException(
              code: 'network',
              message: 'GitHub is unreachable.',
            );
          }
          return {'version': '1.0.3+3', 'installable': installable};
        case 'setEnabled':
          return {
            'installed': '1.0.2+2',
            'enabled': call.arguments,
            'notificationsAllowed': false,
          };
        case 'install':
          installs.add(call.arguments);
          return permission;
      }
      return null;
    });
  });
  tearDown(() => messenger.setMockMethodCallHandler(appUpdatesChannel, null));

  Future<void> open(WidgetTester tester, {String state = 'IDLE'}) async {
    final status = GadgetStatus(
      rootAvailable: true,
      supportAvailable: true,
      udcList: ['test'],
      state: state,
      activeProfileId: null,
      message: null,
    );
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          gadgetStatusStreamProvider.overrideWith(
            (ref) => Stream.value(status),
          ),
        ],
        child: const MaterialApp(home: AppUpdatesScreen()),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets(
    'verified release requires confirmation and handles install permission',
    (tester) async {
      await open(tester);
      expect(find.text('Version 1.0.3+3 available'), findsOneWidget);
      expect(find.text('Android notifications are off'), findsOneWidget);
      await tester.tap(find.byType(SwitchListTile));
      await tester.pumpAndSettle();
      expect(find.text('Android notifications are off'), findsNothing);
      await tester.tap(find.text('Download and install'));
      await tester.pumpAndSettle();
      expect(find.textContaining("outside F-Droid"), findsOneWidget);
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(installs, isEmpty);
      await tester.tap(find.text('Download and install'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Download APK'));
      await tester.pumpAndSettle();
      expect(
        find.textContaining('Allow installs from GadgetFS'),
        findsOneWidget,
      );
      permission = true;
      await tester.tap(find.text('Download and install'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Download APK'));
      await tester.pumpAndSettle();
      expect(find.textContaining('Confirm the update'), findsOneWidget);
      expect(installs, ['1.0.3+3', '1.0.3+3']);
    },
  );

  testWidgets(
    'network failure can retry and unverified release cannot install',
    (tester) async {
      fail = true;
      await open(tester);
      expect(find.text('GitHub is unreachable.'), findsOneWidget);
      fail = false;
      installable = false;
      await tester.tap(find.text('Check for updates'));
      await tester.pumpAndSettle();
      expect(find.text('No verified APK for this device.'), findsOneWidget);
      expect(find.text('Download and install'), findsNothing);
    },
  );

  for (final state in ['ACTIVE', 'ACTIVATING', 'ERROR', 'EXTERNAL']) {
    testWidgets('installer stays disabled during USB $state', (tester) async {
      await open(tester, state: state);
      final button = tester.widget<FilledButton>(
        find.widgetWithText(FilledButton, 'Download and install'),
      );
      expect(button.onPressed, isNull);
      expect(
        find.text('Stop the USB session before updating.'),
        findsOneWidget,
      );
      expect(installs, isEmpty);
    });
  }

  testWidgets('notification opens update navigation on cold and warm launch', (
    tester,
  ) async {
    var pending = true, opened = 0;
    messenger.setMockMethodCallHandler(appUpdatesChannel, (call) async {
      if (call.method == 'takeNavigation') {
        final value = pending;
        pending = false;
        return value;
      }
      return null;
    });
    await tester.pumpWidget(
      UpdateNavigation(
        onOpen: () => opened++,
        child: const MaterialApp(home: SizedBox()),
      ),
    );
    await tester.pumpAndSettle();
    expect(opened, 1);
    pending = true;
    final data = const StandardMethodCodec().encodeMethodCall(
      const MethodCall('openUpdates'),
    );
    await messenger.handlePlatformMessage(appUpdatesChannel.name, data, (_) {});
    await tester.pumpAndSettle();
    expect(opened, 2);
    await messenger.handlePlatformMessage(appUpdatesChannel.name, data, (_) {});
    await tester.pumpAndSettle();
    expect(opened, 2);
  });
}
