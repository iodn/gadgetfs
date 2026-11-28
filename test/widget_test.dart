import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:GadgetFS/core/backend/providers.dart';
import 'package:GadgetFS/core/models/gadget_status.dart';
import 'package:GadgetFS/core/storage/providers.dart';
import 'package:GadgetFS/features/dashboard/dashboard_screen.dart';
import 'package:GadgetFS/features/dashboard/input_controls.dart';
import 'support/fakes.dart';

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets(
    'a peer USB session blocks a second enable and identifies its owner',
    (tester) async {
      final backend = FakeBackend(
        initial: const GadgetStatus(
          rootAvailable: true,
          supportAvailable: true,
          udcList: ['fixture'],
          state: 'EXTERNAL',
          activeProfileId: null,
          message: 'USB gadget enabled by HID Wiggle.',
        ),
      );
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            gadgetBackendProvider.overrideWithValue(backend),
            profileStoreProvider.overrideWithValue(
              MemoryProfileStore([keyboardProfile()]),
            ),
          ],
          child: const MaterialApp(home: DashboardScreen()),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('USB already enabled'), findsOneWidget);
      expect(find.textContaining('HID Wiggle'), findsOneWidget);
      expect(
        tester
            .widget<FilledButton>(find.byKey(const ValueKey('session-toggle')))
            .onPressed,
        isNull,
      );
      expect(find.text('In use'), findsOneWidget);
    },
  );

  testWidgets(
    'failed layout persistence keeps the visible layout aligned with the mapper',
    (tester) async {
      final backend = FakeBackend();
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: KeyboardControls(
              backend: backend,
              enabled: true,
              layout: 12,
              onLayoutChanged: (_) async {
                throw StateError('disk full');
              },
            ),
          ),
        ),
      );
      tester
          .widget<DropdownButton<int>>(find.byType(DropdownButton<int>))
          .onChanged!(14);
      await tester.pumpAndSettle();
      expect(
        tester
            .widget<DropdownButton<int>>(find.byType(DropdownButton<int>))
            .value,
        12,
      );
      expect(find.textContaining('Could not save layout'), findsOneWidget);
    },
  );

  Future<void> keyboard(WidgetTester tester, FakeBackend backend) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: KeyboardControls(
                backend: backend,
                enabled: true,
                layout: 12,
                onLayoutChanged: (_) async {},
              ),
            ),
          ),
        ),
      ),
    );
  }

  testWidgets(
    'literal text uses the text API and Clear never erases the host',
    (tester) async {
      final backend = FakeBackend();
      await keyboard(tester, backend);
      const literal = '  ENTER "test" | \'test\'\n';
      await tester.enterText(
        find.byKey(const ValueKey('keyboard-text')),
        literal,
      );
      await tester.pump();
      expect(backend.texts, isEmpty);
      await tester.tap(find.text('Send text'));
      await tester.pumpAndSettle();
      expect(backend.texts, [(literal, 12)]);
      expect(backend.keys, isEmpty);
      await tester.tap(find.byTooltip('Clear text'));
      await tester.pump();
      expect(backend.texts.length, 1);
      expect(backend.keys, isEmpty);
      expect(
        tester.widget<TextField>(find.byType(TextField)).controller!.text,
        '',
      );
    },
  );

  testWidgets('failed text send retains text and does not report success', (
    tester,
  ) async {
    final backend = FakeBackend()
      ..textFailure = PlatformException(
        code: 'HID',
        message: 'Host not reading',
      );
    await keyboard(tester, backend);
    await tester.enterText(
      find.byKey(const ValueKey('keyboard-text')),
      'retry me',
    );
    await tester.pump();
    await tester.tap(find.text('Send text'));
    await tester.pumpAndSettle();
    expect(find.text('Host not reading'), findsOneWidget);
    expect(find.text('Sent'), findsNothing);
    expect(
      tester.widget<TextField>(find.byType(TextField)).controller!.text,
      'retry me',
    );
    backend.textFailure = null;
    await tester.tap(find.text('Send text'));
    await tester.pumpAndSettle();
    expect(find.text('Sent'), findsOneWidget);
  });

  testWidgets(
    'duplicate sends are blocked and cancellation is immediately available',
    (tester) async {
      final done = Completer<void>();
      final backend = FakeBackend()..textGate = done.future;
      await keyboard(tester, backend);
      await tester.enterText(
        find.byKey(const ValueKey('keyboard-text')),
        'one send',
      );
      await tester.pump();
      await tester.tap(find.text('Send text'));
      await tester.pump();
      expect(find.text('Sending'), findsOneWidget);
      expect(backend.texts.length, 1);
      await tester.tap(find.byTooltip('Cancel sending'));
      await tester.pump();
      expect(backend.cancellations, 1);
      done.complete();
      await tester.pumpAndSettle();
      expect(backend.texts.length, 1);
    },
  );

  testWidgets('named keys do not use the text API', (tester) async {
    final backend = FakeBackend();
    await keyboard(tester, backend);
    await tester.ensureVisible(find.byTooltip('Enter'));
    await tester.tap(find.byTooltip('Enter'));
    await tester.pumpAndSettle();
    expect(backend.keys, ['ENTER']);
    expect(backend.texts, isEmpty);
  });

  testWidgets('mouse drains the complete motion after the gesture stops', (
    tester,
  ) async {
    final backend = FakeBackend();
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: MouseControls(backend: backend, enabled: true)),
      ),
    );
    final pad = find.bySemanticsLabel('Mouse touchpad');
    await tester.drag(pad, const Offset(220, 60));
    await tester.pumpAndSettle();
    final movement = backend.mouse
        .where((report) => report.dx != 0 || report.dy != 0)
        .toList();
    expect(movement, isNotEmpty);
    expect(
      movement.every(
        (report) => report.dx.abs() <= 127 && report.dy.abs() <= 127,
      ),
      isTrue,
    );
    expect(
      movement.fold<int>(0, (sum, report) => sum + report.dx),
      greaterThan(127),
    );
  });

  testWidgets(
    'click always releases its button and wheel signs are consistent',
    (tester) async {
      final backend = FakeBackend();
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(body: MouseControls(backend: backend, enabled: true)),
        ),
      );
      await tester.tap(find.text('Right click'));
      await tester.pumpAndSettle();
      expect(backend.mouse.map((report) => report.buttons), [2, 0]);
      await tester.tap(find.byTooltip('Scroll up'));
      await tester.pumpAndSettle();
      expect(backend.mouse.last.wheel, 1);
      await tester.tap(find.byTooltip('Scroll down'));
      await tester.pumpAndSettle();
      expect(backend.mouse.last.wheel, -1);
    },
  );

  testWidgets(
    'disable remains available when root/support or selected profiles disappear',
    (tester) async {
      final backend = FakeBackend(
        initial: const GadgetStatus(
          rootAvailable: false,
          supportAvailable: false,
          udcList: [],
          state: 'ACTIVE',
          activeProfileId: 'deleted',
          message: null,
        ),
      );
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            gadgetBackendProvider.overrideWithValue(backend),
            profileStoreProvider.overrideWithValue(MemoryProfileStore([])),
          ],
          child: const MaterialApp(home: DashboardScreen()),
        ),
      );
      await tester.pumpAndSettle();
      final button = tester.widget<FilledButton>(
        find.byKey(const ValueKey('session-toggle')),
      );
      expect(button.onPressed, isNotNull);
      await tester.tap(find.text('Disable'));
      await tester.pumpAndSettle();
      expect(backend.disarms, 1);
    },
  );

  testWidgets(
    'auto enable waits for the selected profile instead of a fixed timer',
    (tester) async {
      final profile = keyboardProfile(autoArm: true);
      SharedPreferences.setMockInitialValues({'selectedProfileId': profile.id});
      final backend = FakeBackend();
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            gadgetBackendProvider.overrideWithValue(backend),
            profileStoreProvider.overrideWithValue(
              MemoryProfileStore([profile]),
            ),
          ],
          child: const MaterialApp(home: DashboardScreen()),
        ),
      );
      await tester.pumpAndSettle();
      expect(backend.activations, 1);
      expect(find.text('Disable'), findsOneWidget);
    },
  );

  testWidgets(
    'slow mouse writes drain the final accumulated movement exactly once',
    (tester) async {
      final gate = Completer<void>();
      final backend = FakeBackend()..mouseGate = gate.future;
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(body: MouseControls(backend: backend, enabled: true)),
        ),
      );
      final pad = tester.widget<GestureDetector>(
        find.byWidgetPredicate(
          (widget) => widget is GestureDetector && widget.onPanUpdate != null,
        ),
      );
      pad.onPanUpdate!(
        DragUpdateDetails(
          globalPosition: Offset.zero,
          delta: const Offset(120, 0),
        ),
      );
      await tester.pump();
      expect(backend.mouse.length, 1);
      pad.onPanUpdate!(
        DragUpdateDetails(
          globalPosition: Offset.zero,
          delta: const Offset(30, 0),
        ),
      );
      pad.onPanEnd!(DragEndDetails());
      gate.complete();
      await tester.pumpAndSettle();
      expect(backend.mouse.fold<int>(0, (sum, report) => sum + report.dx), 300);
    },
  );

  testWidgets(
    'leaving mouse controls invalidates queued input and drag state',
    (tester) async {
      final gate = Completer<void>();
      final backend = FakeBackend()..mouseGate = gate.future;
      var enabled = true;
      late StateSetter rebuild;
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: StatefulBuilder(
              builder: (context, setState) {
                rebuild = setState;
                return MouseControls(backend: backend, enabled: enabled);
              },
            ),
          ),
        ),
      );
      await tester.tap(find.byTooltip('Drag with left button'));
      await tester.pump();
      expect(backend.mouse.single.buttons, 1);
      await tester.tap(find.byTooltip('Move right'));
      rebuild(() => enabled = false);
      await tester.pump();
      rebuild(() => enabled = true);
      await tester.pump();
      gate.complete();
      await tester.pumpAndSettle();
      expect(backend.mouse.where((report) => report.dx != 0), isEmpty);
      expect(backend.mouse.last.buttons, 0);
      expect(
        tester
            .widget<IconButton>(
              find.byWidgetPredicate(
                (widget) =>
                    widget is IconButton &&
                    widget.tooltip == 'Drag with left button',
              ),
            )
            .isSelected,
        isFalse,
      );
    },
  );

  testWidgets('failed mouse click still attempts button release', (
    tester,
  ) async {
    final backend = FakeBackend()..mouseFailure = StateError('Host detached');
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: MouseControls(backend: backend, enabled: true)),
      ),
    );
    await tester.tap(find.text('Left click'));
    await tester.pumpAndSettle();
    expect(backend.mouse.map((report) => report.buttons), [1, 0]);
    expect(find.textContaining('Host detached'), findsOneWidget);
  });

  testWidgets('profile load failures do not hide Disable', (tester) async {
    final backend = FakeBackend(
      initial: const GadgetStatus(
        rootAvailable: true,
        supportAvailable: true,
        udcList: ['fixture'],
        state: 'ACTIVE',
        activeProfileId: 'missing-profile',
        message: null,
      ),
    );
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          gadgetBackendProvider.overrideWithValue(backend),
          profileStoreProvider.overrideWithValue(
            MemoryProfileStore([])
              ..loadFailure = const FormatException('Corrupt profiles'),
          ),
        ],
        child: const MaterialApp(home: DashboardScreen()),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.textContaining('Corrupt profiles'), findsWidgets);
    expect(find.text('Disable'), findsOneWidget);
    await tester.tap(find.text('Disable'));
    await tester.pumpAndSettle();
    expect(backend.disarms, 1);
    expect(find.text('Disable'), findsNothing);
  });

  testWidgets(
    'failed activation reports the real error and blocks duplicate requests',
    (tester) async {
      final gate = Completer<void>();
      final backend = FakeBackend()
        ..activateGate = gate.future
        ..activateFailure = PlatformException(
          code: 'USB',
          message: 'USB setup refused',
        );
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            gadgetBackendProvider.overrideWithValue(backend),
            profileStoreProvider.overrideWithValue(
              MemoryProfileStore([keyboardProfile()]),
            ),
          ],
          child: const MaterialApp(home: DashboardScreen()),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Enable'));
      await tester.pump();
      final button = tester.widget<FilledButton>(
        find.byKey(const ValueKey('session-toggle')),
      );
      expect(button.onPressed, isNull);
      expect(backend.activations, 1);
      gate.complete();
      await tester.pumpAndSettle();
      expect(find.text('USB setup refused'), findsOneWidget);
      expect(find.text('Enabled'), findsNothing);
    },
  );
}
