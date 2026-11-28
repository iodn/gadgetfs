import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../app/theme_mode_provider.dart';
import '../../shared/widgets/labeled_dropdown.dart';
import 'widgets/donation_sheet.dart';
import 'widgets/dynamic_colors_tile.dart';

class SettingsScreen extends ConsumerWidget {
  const SettingsScreen({super.key});

  static const repoUrl = 'https://github.com/iodn/gadgetfs';
  static const issuesUrl = 'https://github.com/iodn/gadgetfs/issues';
  static const liberapayUrl = 'https://liberapay.com/KaijinLab/donate';

  void _donate(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      useSafeArea: true,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetContext) => FractionallySizedBox(
        heightFactor: 0.9,
        child: DonationSheet(
          repoUrl: repoUrl,
          btcAddress: 'bc1qtf79uecssueu4u4u86zct46vcs0vcd2cnmvw6f',
          ethAddress: '0xCaCc52Cd2D534D869a5C61dD3cAac57455f3c2fD',
          liberapayUrl: liberapayUrl,
          onCopy: (text, message) async {
            await Clipboard.setData(ClipboardData(text: text));
            if (sheetContext.mounted) {
              ScaffoldMessenger.of(
                sheetContext,
              ).showSnackBar(SnackBar(content: Text(message)));
            }
          },
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final mode = ref.watch(themeModeProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.symmetric(vertical: 8),
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
              child: LabeledDropdown<ThemeMode>(
                value: mode,
                label: 'Appearance',
                icon: Icons.brightness_6_outlined,
                onChanged: (value) async {
                  if (value == null) return;
                  try {
                    await ref
                        .read(themeModeProvider.notifier)
                        .setThemeMode(value);
                  } catch (error) {
                    if (context.mounted) {
                      ScaffoldMessenger.of(
                        context,
                      ).showSnackBar(SnackBar(content: Text('$error')));
                    }
                  }
                },
                items: const [
                  DropdownMenuItem(
                    value: ThemeMode.system,
                    child: Text('System'),
                  ),
                  DropdownMenuItem(
                    value: ThemeMode.light,
                    child: Text('Light'),
                  ),
                  DropdownMenuItem(value: ThemeMode.dark, child: Text('Dark')),
                ],
              ),
            ),
            const DynamicColorsTile(),
            const Divider(),
            ListTile(
              leading: const Icon(Icons.system_update_outlined),
              title: const Text('App updates'),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => context.push('/settings/updates'),
            ),
            ListTile(
              leading: const Icon(Icons.info_outline),
              title: const Text('About GadgetFS'),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => context.push('/settings/about'),
            ),
            ListTile(
              leading: const Icon(Icons.favorite_border),
              title: const Text('Support development'),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => _donate(context),
            ),
          ],
        ),
      ),
    );
  }
}
