import 'package:flutter/material.dart';
import 'package:dynamic_color/dynamic_color.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'router.dart';
import '../shared/theme.dart';
import '../shared/dynamic_color_scheme.dart';
import 'theme_mode_provider.dart';
import 'dynamic_color_provider.dart';
import '../features/settings/update_navigation.dart';

class GadgetFsApp extends ConsumerWidget {
  const GadgetFsApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final router = ref.watch(appRouterProvider);
    final themeMode = ref.watch(themeModeProvider);
    final useDynamic = ref.watch(dynamicColorsProvider);

    return DynamicColorBuilder(
      builder: (lightDynamic, darkDynamic) {
        final light = useDynamic ? toFlutterColorScheme(lightDynamic) : null;
        final dark = useDynamic ? toFlutterColorScheme(darkDynamic) : null;
        return UpdateNavigation(
          onOpen: () => router.go('/settings/updates'),
          child: MaterialApp.router(
            debugShowCheckedModeBanner: false,
            title: 'GadgetFS',
            theme: buildLightTheme(dynamicScheme: light),
            darkTheme: buildDarkTheme(dynamicScheme: dark),
            themeMode: themeMode,
            routerConfig: router,
          ),
        );
      },
    );
  }
}
