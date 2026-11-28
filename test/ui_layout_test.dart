import 'dart:async';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:package_info_plus/package_info_plus.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:go_router/go_router.dart';

import 'package:GadgetFS/core/backend/providers.dart';
import 'package:GadgetFS/core/models/gadget_profile.dart';
import 'package:GadgetFS/core/models/gadget_status.dart';
import 'package:GadgetFS/core/storage/providers.dart';
import 'package:GadgetFS/features/dashboard/dashboard_screen.dart';
import 'package:GadgetFS/features/dashboard/input_controls.dart';
import 'package:GadgetFS/features/profiles/profile_edit_screen.dart';
import 'package:GadgetFS/features/profiles/profiles_screen.dart';
import 'package:GadgetFS/features/settings/settings_screen.dart';
import 'package:GadgetFS/features/settings/about_screen.dart';
import 'package:GadgetFS/shared/theme.dart';
import 'support/fakes.dart';

void main() {
  setUpAll(() async {
    final artifacts = File(Platform.resolvedExecutable).parent.parent.parent;
    final fonts = Directory('${artifacts.path}/material_fonts');
    for (final family in {
      'Roboto': 'Roboto-Regular.ttf',
      'MaterialIcons': 'MaterialIcons-Regular.otf',
    }.entries) {
      final file = File('${fonts.path}/${family.value}');
      if (await file.exists()) {
        final loader = FontLoader(family.key)
          ..addFont(
            file.readAsBytes().then((bytes) => ByteData.sublistView(bytes)),
          );
        await loader.load();
      }
    }
  });
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    PackageInfo.setMockInitialValues(
      appName: 'GadgetFS',
      packageName: 'org.kaijinlab.gadgetfs',
      version: '1.0.2',
      buildNumber: '2',
      buildSignature: '',
    );
  });

  testWidgets(
    'leaving the dashboard releases mouse drag without disabling USB',
    (tester) async {
      final profile = keyboardProfile().copyWith(
        roleType: GadgetRoleType.mouse,
      );
      final backend = FakeBackend(
        initial: GadgetStatus(
          rootAvailable: true,
          supportAvailable: true,
          udcList: const ['fixture'],
          state: 'ACTIVE',
          activeProfileId: profile.id,
          message: null,
        ),
      );
      final router = GoRouter(
        routes: [
          GoRoute(
            path: '/',
            builder: (_, _) => const DashboardScreen(),
            routes: [
              GoRoute(
                path: 'settings',
                builder: (_, _) => const Scaffold(body: Text('Settings page')),
              ),
            ],
          ),
        ],
      );
      addTearDown(router.dispose);
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            gadgetBackendProvider.overrideWithValue(backend),
            profileStoreProvider.overrideWithValue(
              MemoryProfileStore([profile]),
            ),
          ],
          child: MaterialApp.router(routerConfig: router),
        ),
      );
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.byTooltip('Drag with left button'));
      await tester.tap(find.byTooltip('Drag with left button'));
      await tester.pumpAndSettle();
      expect(backend.mouse.last.buttons, 1);
      await tester.tap(find.byTooltip('Settings'));
      await tester.pumpAndSettle();
      expect(find.text('Settings page'), findsOneWidget);
      expect(backend.mouse.last.buttons, 0);
      expect(backend.disarms, 0);
    },
  );

  Future<void> screen(
    WidgetTester tester,
    Widget child, {
    Size size = const Size(375, 812),
    double scale = 1,
    bool dark = false,
    MemoryProfileStore? store,
    FakeBackend? backend,
    GlobalKey? captureKey,
    GoRouter? router,
  }) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          gadgetBackendProvider.overrideWithValue(backend ?? FakeBackend()),
          profileStoreProvider.overrideWithValue(
            store ?? MemoryProfileStore([keyboardProfile()]),
          ),
        ],
        child: RepaintBoundary(
          key: captureKey,
          child: router != null
              ? MaterialApp.router(
                  debugShowCheckedModeBanner: false,
                  theme: dark ? buildDarkTheme() : buildLightTheme(),
                  routerConfig: router,
                  builder: (context, child) => MediaQuery(
                    data: MediaQuery.of(context).copyWith(
                      textScaler: TextScaler.linear(scale),
                      disableAnimations: true,
                    ),
                    child: child!,
                  ),
                )
              : MaterialApp(
                  debugShowCheckedModeBanner: false,
                  theme: dark ? buildDarkTheme() : buildLightTheme(),
                  builder: (context, child) => MediaQuery(
                    data: MediaQuery.of(context).copyWith(
                      textScaler: TextScaler.linear(scale),
                      disableAnimations: true,
                    ),
                    child: child!,
                  ),
                  home: child,
                ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<void> capture(WidgetTester tester, GlobalKey key, String name) async {
    await tester.runAsync(() async {
      final boundary =
          key.currentContext!.findRenderObject()! as RenderRepaintBoundary;
      final picture = await boundary.toImage();
      final data = await picture.toByteData(format: ui.ImageByteFormat.png);
      final file = File('build/ui-checks/$name.png');
      await file.parent.create(recursive: true);
      await file.writeAsBytes(data!.buffer.asUint8List());
      picture.dispose();
    });
  }

  for (final scenario in [
    (name: 'phone-light', size: const Size(375, 812), scale: 1.0, dark: false),
    (name: 'phone-dark', size: const Size(375, 812), scale: 1.0, dark: true),
    (
      name: 'small-large-text',
      size: const Size(320, 740),
      scale: 2.0,
      dark: false,
    ),
    (name: 'largest-text', size: const Size(375, 812), scale: 3.2, dark: true),
    (name: 'landscape', size: const Size(844, 390), scale: 1.0, dark: false),
    (name: 'tablet', size: const Size(1024, 768), scale: 1.0, dark: false),
  ]) {
    testWidgets('dashboard layout ${scenario.name}', (tester) async {
      final profile = keyboardProfile().copyWith(
        roleType: GadgetRoleType.composite,
      );
      final backend = FakeBackend(
        initial: GadgetStatus(
          rootAvailable: true,
          supportAvailable: true,
          udcList: const ['fixture'],
          state: 'ACTIVE',
          activeProfileId: profile.id,
          message: null,
        ),
      );
      final key = GlobalKey();
      await screen(
        tester,
        const DashboardScreen(),
        size: scenario.size,
        scale: scenario.scale,
        dark: scenario.dark,
        store: MemoryProfileStore([profile]),
        backend: backend,
        captureKey: key,
      );
      expect(tester.takeException(), isNull);
      await capture(tester, key, 'dashboard-${scenario.name}');
      await tester.scrollUntilVisible(
        find.byTooltip('Enter'),
        200,
        scrollable: find.byType(Scrollable).first,
      );
      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.byTooltip('Mouse'));
      await tester.tap(find.byTooltip('Mouse'));
      await tester.pumpAndSettle();
      tester
          .state<ScrollableState>(find.byType(Scrollable).first)
          .position
          .jumpTo(0);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      await capture(tester, key, 'mouse-${scenario.name}');
    });
  }

  testWidgets('settings and About are compact, scaled, and disclaimer free', (
    tester,
  ) async {
    final key = GlobalKey();
    final router = GoRouter(
      routes: [
        GoRoute(path: '/', builder: (_, _) => const SettingsScreen()),
        GoRoute(
          path: '/settings/about',
          builder: (_, _) => const AboutScreen(
            repoUrl: SettingsScreen.repoUrl,
            issuesUrl: SettingsScreen.issuesUrl,
            liberapayUrl: SettingsScreen.liberapayUrl,
          ),
        ),
      ],
    );
    addTearDown(router.dispose);
    await screen(
      tester,
      const SettingsScreen(),
      size: const Size(320, 740),
      scale: 2,
      dark: true,
      captureKey: key,
      router: router,
    );
    expect(find.textContaining('disclaimer'), findsNothing);
    expect(find.text('About GadgetFS'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await capture(tester, key, 'settings-large-text');
    await tester.tap(find.text('About GadgetFS'));
    await tester.pumpAndSettle();
    expect(find.text('Source code'), findsOneWidget);
    expect(find.textContaining('No warranty'), findsNothing);
    expect(tester.takeException(), isNull);
    await capture(tester, key, 'about-large-text');
  });

  testWidgets('About renders the bundled logo and real build metadata', (
    tester,
  ) async {
    final key = GlobalKey();
    await screen(
      tester,
      const AboutScreen(
        repoUrl: SettingsScreen.repoUrl,
        issuesUrl: SettingsScreen.issuesUrl,
        liberapayUrl: SettingsScreen.liberapayUrl,
      ),
      captureKey: key,
    );
    expect(find.text('1.0.2+2'), findsOneWidget);
    expect(find.byType(Image), findsOneWidget);
    expect(tester.takeException(), isNull);
    await capture(tester, key, 'about');
  });

  testWidgets('profile editor waits for loading and retains a failed save', (
    tester,
  ) async {
    final load = Completer<void>();
    final store = MemoryProfileStore([])..loadGate = load.future;
    tester.view.physicalSize = const Size(375, 812);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          profileStoreProvider.overrideWithValue(store),
          gadgetBackendProvider.overrideWithValue(FakeBackend()),
        ],
        child: const MaterialApp(home: ProfileEditScreen()),
      ),
    );
    await tester.pump();
    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    expect(tester.takeException(), isNull);
    load.complete();
    await tester.pumpAndSettle();
    expect(find.text('New profile'), findsOneWidget);
    expect(tester.takeException(), isNull);
    store.failSave = true;
    await tester.tap(find.text('Save profile'));
    await tester.pumpAndSettle();
    expect(find.textContaining('Could not finish saving'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'profile invalid USB IDs are not silently replaced with defaults',
    (tester) async {
      await screen(tester, const ProfileEditScreen());
      await tester.tap(find.text('USB identity'));
      await tester.pumpAndSettle();
      final field = find.widgetWithText(TextFormField, 'Vendor ID (hex)');
      await tester.ensureVisible(field);
      await tester.enterText(field, 'not hex');
      await tester.tap(find.text('Save profile'));
      await tester.pumpAndSettle();
      expect(find.text('Use 1 to 4 hex digits'), findsOneWidget);
      expect(find.text('Edit profile'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('single-form profile editor fits small screens and large text', (
    tester,
  ) async {
    final key = GlobalKey();
    await screen(
      tester,
      const ProfileEditScreen(),
      size: const Size(320, 740),
      scale: 2,
      captureKey: key,
    );
    expect(tester.takeException(), isNull);
    expect(find.byType(Stepper), findsNothing);
    await capture(tester, key, 'profile-editor-large-text');
    await tester.scrollUntilVisible(
      find.text('Automation'),
      200,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.tap(find.text('Automation'));
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
  });

  testWidgets('profile selection menu actually selects the chosen profile', (
    tester,
  ) async {
    final profile = keyboardProfile();
    await screen(
      tester,
      const ProfilesScreen(),
      store: MemoryProfileStore([profile]),
    );
    await tester.tap(find.byType(PopupMenuButton<String>));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Select'));
    await tester.pumpAndSettle();
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString('selectedProfileId'), profile.id);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'composite tool changes preserve the text draft and release mouse drag',
    (tester) async {
      final backend = FakeBackend();
      final profile = keyboardProfile().copyWith(
        roleType: GadgetRoleType.composite,
      );
      await screen(
        tester,
        Scaffold(
          body: SingleChildScrollView(
            child: GadgetInputControls(
              backend: backend,
              enabled: true,
              profile: profile,
              onLayoutChanged: (_) async {},
            ),
          ),
        ),
      );
      await tester.enterText(
        find.byKey(const ValueKey('keyboard-text')),
        'keep my draft',
      );
      await tester.tap(find.byTooltip('Mouse'));
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.byTooltip('Drag with left button'));
      await tester.tap(find.byTooltip('Drag with left button'));
      await tester.pumpAndSettle();
      expect(backend.mouse.last.buttons, 1);
      await tester.ensureVisible(find.byTooltip('Keyboard'));
      await tester.tap(find.byTooltip('Keyboard'));
      await tester.pumpAndSettle();
      expect(backend.mouse.last.buttons, 0);
      expect(
        tester
            .widget<TextField>(find.byKey(const ValueKey('keyboard-text')))
            .controller!
            .text,
        'keep my draft',
      );
    },
  );
}
