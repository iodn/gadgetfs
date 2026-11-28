import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../../app/dynamic_color_provider.dart';

class DynamicColorsTile extends ConsumerWidget {
  const DynamicColorsTile({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final useDynamic = ref.watch(dynamicColorsProvider);
    final cs = Theme.of(context).colorScheme;

    return ListTile(
      leading: Icon(Icons.palette_rounded, color: cs.primary),
      title: const Text('System colors'),
      trailing: Switch.adaptive(
        value: useDynamic,
        onChanged: (v) async {
          try {
            await ref.read(dynamicColorsProvider.notifier).setEnabled(v);
            HapticFeedback.selectionClick();
          } catch (error) {
            if (context.mounted) {
              ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('$error')));
            }
          }
        },
      ),
    );
  }
}
