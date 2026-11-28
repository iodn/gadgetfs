import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../core/platform/operation_error.dart';
import '../../core/backend/providers.dart';
import '../../core/models/gadget_profile.dart';
import '../../core/models/gadget_status.dart';
import '../../core/storage/providers.dart';
import '../../shared/widgets/labeled_dropdown.dart';
import 'input_controls.dart';

class DashboardScreen extends ConsumerStatefulWidget {
  const DashboardScreen({super.key});

  @override
  ConsumerState<DashboardScreen> createState() => _DashboardScreenState();
}

class _DashboardScreenState extends ConsumerState<DashboardScreen> {
  bool _busy = false;
  String? _operation;
  String? _error;

  @override
  void initState() {
    super.initState();
    Future<void>.microtask(_autoActivate);
  }

  GadgetProfile? _selected(List<GadgetProfile> profiles, String? id) {
    if (profiles.isEmpty) return null;
    return profiles.firstWhere(
      (profile) => profile.id == id,
      orElse: () => profiles.first,
    );
  }

  Future<void> _autoActivate() async {
    try {
      await ref.read(selectedProfileIdProvider.notifier).ready;
      final profiles = await ref.read(profilesProvider.future);
      final status = await ref.read(gadgetStatusStreamProvider.future);
      if (!mounted) return;
      final latest = ref.read(gadgetStatusStreamProvider).value ?? status;
      if (!latest.isIdle || !latest.rootAvailable || !latest.supportAvailable)
        return;
      final selectedId = ref.read(selectedProfileIdProvider);
      if (selectedId != null &&
          !profiles.any((profile) => profile.id == selectedId))
        return;
      final profile = _selected(profiles, selectedId);
      if (profile?.activateOnOpen == true) {
        await _run(
          'Enabling',
          () => ref.read(gadgetBackendProvider).activateProfile(profile!),
        );
      }
    } catch (error) {
      if (mounted) setState(() => _error = operationError(error));
    }
  }

  Future<void> _run(String label, Future<void> Function() operation) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _operation = label;
      _error = null;
    });
    try {
      await operation();
    } catch (error) {
      if (mounted) setState(() => _error = operationError(error));
    } finally {
      if (mounted)
        setState(() {
          _busy = false;
          _operation = null;
        });
    }
  }

  @override
  Widget build(BuildContext context) {
    final profiles = ref.watch(profilesProvider);
    final status = ref.watch(gadgetStatusStreamProvider);
    final selectedId = ref.watch(selectedProfileIdProvider);
    return Scaffold(
      appBar: AppBar(
        title: const Text('GadgetFS'),
        actions: [
          IconButton(
            tooltip: 'Profiles',
            onPressed: _busy ? null : () => context.go('/profiles'),
            icon: const Icon(Icons.tune),
          ),
          IconButton(
            tooltip: 'Settings',
            onPressed: () => context.go('/settings'),
            icon: const Icon(Icons.settings_outlined),
          ),
          PopupMenuButton<String>(
            tooltip: 'Tools',
            onSelected: (path) => context.go(path),
            itemBuilder: (_) => const [
              PopupMenuItem(value: '/logs', child: Text('Logs')),
              PopupMenuItem(value: '/diagnostics', child: Text('Diagnostics')),
              PopupMenuItem(value: '/device-info', child: Text('Device info')),
            ],
          ),
        ],
      ),
      body: SafeArea(
        child: profiles.when(
          loading: () => const Center(child: CircularProgressIndicator()),
          error: (error, _) => _loadError(
            'Profiles: $error',
            () => ref.invalidate(profilesProvider),
          ),
          data: (items) => status.when(
            loading: () => const Center(child: CircularProgressIndicator()),
            error: (error, _) => _loadError(
              'USB status: $error',
              () => ref.invalidate(gadgetStatusStreamProvider),
            ),
            data: (current) =>
                _body(items, _selected(items, selectedId), current),
          ),
        ),
      ),
    );
  }

  Widget _loadError(String error, VoidCallback retry) => Center(
    child: Padding(
      padding: const EdgeInsets.all(24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(error),
          if (_error != null && _error != error) Text(_error!),
          const SizedBox(height: 16),
          FilledButton.icon(
            onPressed: retry,
            icon: const Icon(Icons.refresh),
            label: const Text('Retry'),
          ),
          if (ref.watch(gadgetStatusStreamProvider).value?.isActive == true ||
              ref.watch(gadgetStatusStreamProvider).value?.isError == true)
            FilledButton.icon(
              onPressed: _busy
                  ? null
                  : () => _run(
                      'Disabling',
                      ref.read(gadgetBackendProvider).deactivate,
                    ),
              icon: const Icon(Icons.stop),
              label: Text(_busy ? 'Disabling' : 'Disable'),
            ),
          TextButton(
            onPressed: () => context.go('/diagnostics'),
            child: const Text('Diagnostics'),
          ),
        ],
      ),
    ),
  );

  Widget _body(
    List<GadgetProfile> profiles,
    GadgetProfile? selected,
    GadgetStatus status,
  ) {
    final backend = ref.read(gadgetBackendProvider);
    final visible = ModalRoute.of(context)?.isCurrent ?? true;
    final busy = _busy || status.state == 'ACTIVATING';
    final canEnable =
        !busy &&
        status.isIdle &&
        selected != null &&
        status.rootAvailable &&
        status.supportAvailable;
    final canDisable = !busy && (status.isActive || status.isError);
    GadgetProfile? active;
    for (final profile in profiles) {
      if (profile.id == status.activeProfileId) active = profile;
    }
    final toolsProfile = status.isActive ? active : selected;
    final cs = Theme.of(context).colorScheme;
    final message = _error ?? status.message;
    final stateLabel = busy
        ? (_operation ?? 'Updating session')
        : status.state == 'EXTERNAL'
        ? 'USB already enabled'
        : status.isActive
        ? 'Enabled'
        : status.isError
        ? 'Session error'
        : 'Disabled';

    return Align(
      alignment: Alignment.topCenter,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 840),
        child: ListView(
          padding: const EdgeInsets.fromLTRB(16, 16, 16, 32),
          children: [
            if (status.isActive &&
                MediaQuery.textScalerOf(context).scale(14) <= 24)
              Row(
                children: [
                  const Icon(Icons.usb),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          active?.name ?? 'USB session',
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: Theme.of(context).textTheme.titleMedium,
                        ),
                        Semantics(liveRegion: true, child: Text(stateLabel)),
                      ],
                    ),
                  ),
                  const SizedBox(width: 12),
                  FilledButton.icon(
                    key: const ValueKey('session-toggle'),
                    onPressed: canDisable
                        ? () => _run('Disabling', backend.deactivate)
                        : null,
                    icon: const Icon(Icons.stop),
                    label: const Text('Disable'),
                  ),
                ],
              )
            else ...[
              Row(
                children: [
                  if (busy)
                    const SizedBox(
                      width: 24,
                      height: 24,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  else
                    Icon(
                      status.state == 'EXTERNAL'
                          ? Icons.usb
                          : status.isError
                          ? Icons.error_outline
                          : status.isActive
                          ? Icons.usb
                          : Icons.usb_off,
                      color: status.isError ? cs.error : cs.primary,
                    ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Semantics(
                      liveRegion: true,
                      child: Text(
                        stateLabel,
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 16),
              LabeledDropdown<String>(
                value: selected?.id,
                label: 'Profile',
                items: [
                  for (final profile in profiles)
                    DropdownMenuItem(
                      value: profile.id,
                      child: Text(
                        profile.name,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                ],
                onChanged: busy || status.isActive
                    ? null
                    : (id) => _run(
                        'Selecting profile',
                        () => ref
                            .read(selectedProfileIdProvider.notifier)
                            .setSelected(id),
                      ),
              ),
              const SizedBox(height: 12),
              if (profiles.isEmpty && !status.isActive && !status.isError)
                FilledButton.icon(
                  onPressed: () => context.go('/profiles/new'),
                  icon: const Icon(Icons.add),
                  label: const Text('Create profile'),
                )
              else
                FilledButton.icon(
                  key: const ValueKey('session-toggle'),
                  onPressed: canDisable
                      ? () => _run('Disabling', backend.deactivate)
                      : canEnable
                      ? () => _run(
                          'Enabling',
                          () => backend.activateProfile(selected),
                        )
                      : null,
                  icon: Icon(
                    status.isActive || status.isError
                        ? Icons.stop
                        : Icons.play_arrow,
                  ),
                  label: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 12),
                    child: Text(
                      status.state == 'EXTERNAL'
                          ? 'In use'
                          : status.isError
                          ? 'Retry disable'
                          : status.isActive
                          ? 'Disable'
                          : 'Enable',
                    ),
                  ),
                ),
            ],
            if (!status.rootAvailable || !status.supportAvailable)
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: Text(
                  !status.rootAvailable
                      ? 'Root unavailable'
                      : 'USB gadget support unavailable',
                ),
              ),
            if (message != null && message.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: Semantics(
                  liveRegion: true,
                  child: Text(
                    message,
                    style: TextStyle(
                      color: status.isError || _error != null
                          ? cs.error
                          : cs.onSurfaceVariant,
                    ),
                  ),
                ),
              ),
            if (status.isError)
              Align(
                alignment: Alignment.centerLeft,
                child: TextButton.icon(
                  onPressed: () => context.go('/diagnostics'),
                  icon: const Icon(Icons.bug_report_outlined),
                  label: const Text('Diagnostics'),
                ),
              ),
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 16),
              child: Divider(),
            ),
            if (toolsProfile != null) ...[
              GadgetInputControls(
                key: ValueKey(toolsProfile.id),
                backend: backend,
                profile: toolsProfile,
                enabled: status.isActive && active != null && !busy && visible,
                onLayoutChanged: (layout) => ref
                    .read(profilesProvider.notifier)
                    .upsert(toolsProfile.copyWith(keyboardLayout: layout)),
              ),
              const SizedBox(height: 24),
              ExpansionTile(
                tilePadding: EdgeInsets.zero,
                title: const Text('Profile USB identity'),
                leading: const Icon(Icons.usb_outlined),
                children: [
                  for (final entry in {
                    'Role': gadgetRoleTypeToString(toolsProfile.roleType),
                    'VID:PID':
                        '${toolsProfile.vendorId.toRadixString(16).padLeft(4, '0')}:${toolsProfile.productId.toRadixString(16).padLeft(4, '0')}',
                    'Manufacturer': toolsProfile.manufacturer,
                    'Product': toolsProfile.product,
                    'Serial': toolsProfile.serialNumber,
                  }.entries)
                    ListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      title: Text(entry.key),
                      subtitle: SelectableText(entry.value),
                    ),
                ],
              ),
            ],
          ],
        ),
      ),
    );
  }
}
