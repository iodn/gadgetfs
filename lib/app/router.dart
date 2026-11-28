import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import '../features/settings/settings_screen.dart';
import '../features/settings/app_updates_screen.dart';
import '../features/settings/about_screen.dart';
import '../features/dashboard/dashboard_screen.dart';
import '../features/diagnostics/diagnostics_screen.dart';
import '../features/device_info/device_info_screen.dart';
import '../features/logs/logs_screen.dart';
import '../features/profiles/profile_edit_screen.dart';
import '../features/profiles/profiles_screen.dart';

final appRouterProvider = Provider<GoRouter>((ref) {
  return GoRouter(
    routes: [
      GoRoute(
        path: '/',
        name: 'dashboard',
        builder: (context, state) => const DashboardScreen(),
        routes: [
          GoRoute(
            path: 'profiles',
            name: 'profiles',
            builder: (context, state) => const ProfilesScreen(),
          ),
          GoRoute(
            path: 'profiles/new',
            name: 'profile_new',
            builder: (context, state) => const ProfileEditScreen(),
          ),
          GoRoute(
            path: 'profiles/:id',
            name: 'profile_edit',
            builder: (context, state) =>
                ProfileEditScreen(profileId: state.pathParameters['id']!),
          ),
          GoRoute(
            path: 'logs',
            name: 'logs',
            builder: (context, state) => const LogsScreen(),
          ),
          GoRoute(
            path: 'diagnostics',
            name: 'diagnostics',
            builder: (context, state) => const DiagnosticsScreen(),
          ),
          GoRoute(
            path: 'device-info',
            name: 'device_info',
            builder: (context, state) => const DeviceInfoScreen(),
          ),
          GoRoute(
            path: 'settings',
            name: 'settings',
            builder: (context, state) => const SettingsScreen(),
            routes: [
              GoRoute(
                path: 'updates',
                builder: (context, state) => const AppUpdatesScreen(),
              ),
              GoRoute(
                path: 'about',
                builder: (context, state) => const AboutScreen(
                  repoUrl: SettingsScreen.repoUrl,
                  issuesUrl: SettingsScreen.issuesUrl,
                  liberapayUrl: SettingsScreen.liberapayUrl,
                ),
                routes: [
                  GoRoute(
                    path: 'licenses',
                    builder: (context, state) => LicensePage(
                      applicationName: 'GadgetFS',
                      applicationVersion: state.extra as String?,
                    ),
                  ),
                ],
              ),
            ],
          ),
        ],
      ),
    ],
  );
});
