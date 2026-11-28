import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../core/backend/providers.dart';
import '../../core/models/gadget_profile.dart';
import '../../core/storage/providers.dart';
import '../../core/models/keyboard_layouts.dart';
import '../../core/platform/operation_error.dart';

import '../../core/usbids/usbids_models.dart';
import '../../core/usbids/usbids_providers.dart';
import '../../core/usbids/usbids_repository.dart';

class ProfileEditScreen extends ConsumerStatefulWidget {
  final String? profileId;
  const ProfileEditScreen({super.key, this.profileId});

  @override
  ConsumerState<ProfileEditScreen> createState() => _ProfileEditScreenState();
}

class _ProfileEditScreenState extends ConsumerState<ProfileEditScreen> {
  final _formKey = GlobalKey<FormState>();
  bool _identityOpen = false;
  String? _saveError;
  late GadgetProfile _draft;

  final _nameCtrl = TextEditingController();
  final _descCtrl = TextEditingController();
  final _vidCtrl = TextEditingController();
  final _pidCtrl = TextEditingController();
  final _manuCtrl = TextEditingController();
  final _prodCtrl = TextEditingController();
  final _snCtrl = TextEditingController();

  bool _loaded = false;
  bool _loading = false;
  bool _saving = false;
  String? _loadError;

  // DB mode state
  bool _fillStringsFromDb = true;

  UsbVendor? _selectedVendor;
  UsbProductHit? _selectedGlobalHit;

  // Track manual edits to strings so we don't stomp unexpectedly
  bool _suppressDirty = false;
  bool _manuDirty = false;
  bool _prodDirty = false;
  String? _lastAutoManu;
  String? _lastAutoProd;

  @override
  void initState() {
    super.initState();

    _manuCtrl.addListener(() {
      if (_loaded && !_suppressDirty) _manuDirty = true;
    });
    _prodCtrl.addListener(() {
      if (_loaded && !_suppressDirty) _prodDirty = true;
    });
    unawaited(_loadIfNeeded());
  }

  @override
  void dispose() {
    _nameCtrl.dispose();
    _descCtrl.dispose();
    _vidCtrl.dispose();
    _pidCtrl.dispose();
    _manuCtrl.dispose();
    _prodCtrl.dispose();
    _snCtrl.dispose();
    super.dispose();
  }

  void _setCtrl(TextEditingController ctrl, String v) {
    _suppressDirty = true;
    ctrl.text = v;
    _suppressDirty = false;
  }

  String _toHex4(int v) =>
      '0x${v.toRadixString(16).padLeft(4, '0').toUpperCase()}';

  int? _parseHex4(String s) {
    final t = s.trim().toLowerCase();
    final cleaned = t.startsWith('0x') ? t.substring(2) : t;
    if (cleaned.isEmpty) return null;
    if (!RegExp(r'^[0-9a-f]{1,4}$').hasMatch(cleaned)) return null;
    return int.tryParse(cleaned, radix: 16);
  }

  Future<void> _loadIfNeeded() async {
    if (_loaded || _loading) return;
    _loading = true;
    try {
      final profiles = await ref.read(profilesProvider.future);
      if (!mounted) return;
      GadgetProfile profile;

      if (widget.profileId != null) {
        profile = profiles.firstWhere(
          (p) => p.id == widget.profileId,
          orElse: () => throw StateError('Profile no longer exists.'),
        );
      } else {
        profile = GadgetProfile.create(
          name: 'New Profile',
          roleType: GadgetRoleType.mouse,
        );
      }

      _draft = profile;

      _setCtrl(_nameCtrl, profile.name);
      _setCtrl(_descCtrl, profile.description);
      _setCtrl(_vidCtrl, _toHex4(profile.vendorId));
      _setCtrl(_pidCtrl, _toHex4(profile.productId));
      _setCtrl(_manuCtrl, profile.manufacturer);
      _setCtrl(_prodCtrl, profile.product);
      _setCtrl(_snCtrl, profile.serialNumber);

      _manuDirty = false;
      _prodDirty = false;

      _loaded = true;
      if (mounted) setState(() {});
    } catch (error) {
      if (mounted) setState(() => _loadError = '$error');
    } finally {
      _loading = false;
    }
  }

  void _applyDbSelection({
    required int vid,
    required int pid,
    String? vendorName,
    String? productName,
  }) {
    _setCtrl(_vidCtrl, _toHex4(vid));
    _setCtrl(_pidCtrl, _toHex4(pid));

    if (_fillStringsFromDb) {
      // Overwrite only if the user hasn't meaningfully changed it,
      // or if it's empty, or if it still equals last autofill value.
      final currentManu = _manuCtrl.text.trim();
      final currentProd = _prodCtrl.text.trim();

      final canOverwriteManu =
          !_manuDirty ||
          currentManu.isEmpty ||
          (_lastAutoManu != null && currentManu == _lastAutoManu);
      final canOverwriteProd =
          !_prodDirty ||
          currentProd.isEmpty ||
          (_lastAutoProd != null && currentProd == _lastAutoProd);

      _suppressDirty = true;

      if (vendorName != null &&
          vendorName.trim().isNotEmpty &&
          canOverwriteManu) {
        _manuCtrl.text = vendorName.trim();
        _lastAutoManu = vendorName.trim();
      }
      if (productName != null &&
          productName.trim().isNotEmpty &&
          canOverwriteProd) {
        _prodCtrl.text = productName.trim();
        _lastAutoProd = productName.trim();
      }

      _suppressDirty = false;
    }
  }

  Future<void> _save() async {
    if (_saving || !_loaded) return;
    setState(() => _saveError = null);
    final name = _nameCtrl.text.trim();
    final formValid = _formKey.currentState?.validate() ?? false;
    if (name.isEmpty) return;

    final vid = _parseHex4(_vidCtrl.text);
    final pid = _parseHex4(_pidCtrl.text);
    if (vid == null || pid == null) {
      setState(() {
        _identityOpen = true;
      });
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) _formKey.currentState?.validate();
      });
      return;
    }
    if (!formValid) return;
    final status = ref.read(gadgetStatusStreamProvider).value;
    if (status?.activeProfileId == _draft.id &&
        (status?.isActive == true || status?.state == 'ACTIVATING')) {
      setState(
        () =>
            _saveError = 'Disable this profile before editing its USB settings.',
      );
      return;
    }

    final next = _draft.copyWith(
      name: name,
      description: _descCtrl.text.trim(),
      vendorId: vid,
      productId: pid,
      manufacturer: _manuCtrl.text.trim().isEmpty
          ? 'GadgetFS'
          : _manuCtrl.text.trim(),
      product: _prodCtrl.text.trim().isEmpty ? 'Gadget' : _prodCtrl.text.trim(),
      serialNumber: _snCtrl.text.trim().isEmpty ? '0001' : _snCtrl.text.trim(),
    );

    setState(() => _saving = true);
    FocusScope.of(context).unfocus();
    try {
      await ref.read(profilesProvider.notifier).upsert(next);
      await ref.read(selectedProfileIdProvider.notifier).setSelected(next.id);
      final backend = ref.read(gadgetBackendProvider);
      if (next.createAtBoot && next.activateAtBoot) {
        await backend.setBootProfile(next.toJson());
      } else {
        await backend.clearBootProfile(profileId: next.id);
      }
      if (mounted) {
        context.go('/');
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(const SnackBar(content: Text('Profile saved')));
      }
    } catch (error) {
      if (mounted)
        setState(
          () =>
              _saveError = 'Could not finish saving: ${operationError(error)}',
        );
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<UsbVendor?> _pickVendor(BuildContext context) async {
    final repo = ref.read(usbIdsRepositoryProvider);
    return showModalBottomSheet<UsbVendor>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (_) => _VendorPickerSheet(repo: repo),
    );
  }

  Future<UsbProduct?> _pickProductForVendor(
    BuildContext context,
    int vid,
    String vendorName,
  ) async {
    final repo = ref.read(usbIdsRepositoryProvider);
    return showModalBottomSheet<UsbProduct>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (_) => _VendorProductPickerSheet(
        repo: repo,
        vid: vid,
        vendorName: vendorName,
      ),
    );
  }

  Future<UsbProductHit?> _pickProductGlobal(BuildContext context) async {
    final repo = ref.read(usbIdsRepositoryProvider);
    return showModalBottomSheet<UsbProductHit>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (_) => _GlobalProductPickerSheet(repo: repo),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (_loadError != null) {
      return Scaffold(
        appBar: AppBar(title: const Text('Profile')),
        body: Center(
          child: Padding(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(_loadError!),
                const SizedBox(height: 12),
                FilledButton.icon(
                  onPressed: () {
                    ref.invalidate(profilesProvider);
                    setState(() => _loadError = null);
                    unawaited(_loadIfNeeded());
                  },
                  icon: const Icon(Icons.refresh),
                  label: const Text('Retry'),
                ),
              ],
            ),
          ),
        ),
      );
    }
    if (!_loaded)
      return const Scaffold(body: Center(child: CircularProgressIndicator()));

    return Scaffold(
      appBar: AppBar(
        title: Text(widget.profileId == null ? 'New profile' : 'Edit profile'),
      ),
      bottomNavigationBar: SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
          child: FilledButton.icon(
            onPressed: _saving ? null : _save,
            icon: _saving
                ? const SizedBox(
                    width: 18,
                    height: 18,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : const Icon(Icons.save_outlined),
            label: Text(_saving ? 'Saving' : 'Save profile'),
          ),
        ),
      ),
      body: SafeArea(
        child: Align(
          alignment: Alignment.topCenter,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 720),
            child: Form(
              key: _formKey,
              child: ListView(
                padding: const EdgeInsets.all(16),
                children: [
                  if (_saveError != null)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 16),
                      child: Text(
                        _saveError!,
                        style: TextStyle(
                          color: Theme.of(context).colorScheme.error,
                        ),
                      ),
                    ),
                  TextFormField(
                    controller: _nameCtrl,
                    enabled: !_saving,
                    decoration: const InputDecoration(labelText: 'Name'),
                    validator: (value) => value == null || value.trim().isEmpty
                        ? 'Name is required'
                        : null,
                  ),
                  const SizedBox(height: 16),
                  DropdownButtonFormField<GadgetRoleType>(
                    key: ValueKey(_draft.roleType),
                    initialValue: _draft.roleType,
                    itemHeight: null,
                    isExpanded: true,
                    decoration: const InputDecoration(labelText: 'USB role'),
                    items: [
                      for (final role in GadgetRoleType.values)
                        DropdownMenuItem(
                          value: role,
                          child: Text(
                            _roleLabel(role),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                    ],
                    onChanged: _saving
                        ? null
                        : (value) {
                            if (value != null)
                              setState(
                                () => _draft = _draft.copyWith(roleType: value),
                              );
                          },
                  ),
                  const SizedBox(height: 16),
                  TextFormField(
                    controller: _descCtrl,
                    enabled: !_saving,
                    minLines: 1,
                    maxLines: 3,
                    decoration: const InputDecoration(
                      labelText: 'Description',
                    ),
                  ),
                  if (_draft.roleType == GadgetRoleType.keyboard ||
                      _draft.roleType == GadgetRoleType.composite) ...[
                    const SizedBox(height: 16),
                    DropdownButtonFormField<int>(
                      key: ValueKey(_draft.keyboardLayout),
                      initialValue:
                          keyboardLayouts.containsKey(_draft.keyboardLayout)
                          ? _draft.keyboardLayout
                          : 0,
                      isExpanded: true,
                      decoration: const InputDecoration(
                        labelText: 'Host keyboard layout',
                      ),
                      items: [
                        for (final entry in keyboardLayouts.entries)
                          DropdownMenuItem(
                            value: entry.key,
                            child: Text(entry.value),
                          ),
                      ],
                      onChanged: _saving
                          ? null
                          : (value) {
                              if (value != null)
                                setState(
                                  () => _draft = _draft.copyWith(
                                    keyboardLayout: value,
                                  ),
                                );
                            },
                    ),
                  ],
                  const SizedBox(height: 16),
                  ExpansionTile(
                    key: ValueKey(_identityOpen),
                    initiallyExpanded: _identityOpen,
                    maintainState: true,
                    tilePadding: EdgeInsets.zero,
                    leading: const Icon(Icons.usb),
                    title: const Text('USB identity'),
                    children: [
                      Wrap(
                        spacing: 8,
                        runSpacing: 8,
                        children: [
                          OutlinedButton.icon(
                            onPressed: _saving ? null : _findVendor,
                            icon: const Icon(Icons.search),
                            label: const Text('Find vendor'),
                          ),
                          OutlinedButton.icon(
                            onPressed:
                                _saving || _parseHex4(_vidCtrl.text) == null
                                ? null
                                : _findProduct,
                            icon: const Icon(Icons.manage_search),
                            label: const Text('Find product'),
                          ),
                          OutlinedButton.icon(
                            onPressed: _saving ? null : _findGlobalProduct,
                            icon: const Icon(Icons.travel_explore),
                            label: const Text('Search all products'),
                          ),
                        ],
                      ),
                      SwitchListTile(
                        contentPadding: EdgeInsets.zero,
                        title: const Text('Use names from database'),
                        value: _fillStringsFromDb,
                        onChanged: _saving
                            ? null
                            : (value) =>
                                  setState(() => _fillStringsFromDb = value),
                      ),
                      if (_selectedGlobalHit != null)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 12),
                          child: Text(_selectedGlobalHit!.productName),
                        ),
                      TextFormField(
                        controller: _vidCtrl,
                        enabled: !_saving,
                        decoration: const InputDecoration(
                          labelText: 'Vendor ID (hex)',
                        ),
                        onChanged: (_) => setState(() {}),
                        validator: (value) => _parseHex4(value ?? '') == null
                            ? 'Use 1 to 4 hex digits'
                            : null,
                      ),
                      const SizedBox(height: 16),
                      TextFormField(
                        controller: _pidCtrl,
                        enabled: !_saving,
                        decoration: const InputDecoration(
                          labelText: 'Product ID (hex)',
                        ),
                        validator: (value) => _parseHex4(value ?? '') == null
                            ? 'Use 1 to 4 hex digits'
                            : null,
                      ),
                      const SizedBox(height: 16),
                      for (final field in [
                        (_manuCtrl, 'Manufacturer'),
                        (_prodCtrl, 'Product'),
                        (_snCtrl, 'Serial number'),
                      ]) ...[
                        TextFormField(
                          controller: field.$1,
                          enabled: !_saving,
                          decoration: InputDecoration(labelText: field.$2),
                        ),
                        const SizedBox(height: 16),
                      ],
                    ],
                  ),
                  ExpansionTile(
                    tilePadding: EdgeInsets.zero,
                    leading: const Icon(Icons.schedule),
                    title: const Text('Automation'),
                    children: [
                      SwitchListTile(
                        contentPadding: EdgeInsets.zero,
                        title: const Text('Enable on open'),
                        value: _draft.activateOnOpen,
                        onChanged: _saving
                            ? null
                            : (value) => setState(
                                () => _draft = _draft.copyWith(
                                  activateOnOpen: value,
                                ),
                              ),
                      ),
                      SwitchListTile(
                        contentPadding: EdgeInsets.zero,
                        title: const Text('Enable at boot'),
                        value: _draft.createAtBoot && _draft.activateAtBoot,
                        onChanged: _saving
                            ? null
                            : (value) => setState(
                                () => _draft = _draft.copyWith(
                                  createAtBoot: value,
                                  activateAtBoot: value,
                                ),
                              ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  Future<void> _findVendor() async {
    final vendor = await _pickVendor(context);
    if (!mounted || vendor == null) return;
    setState(() {
      _selectedVendor = vendor;
      _selectedGlobalHit = null;
      _applyDbSelection(
        vid: vendor.vid,
        pid: _parseHex4(_pidCtrl.text) ?? 0x0104,
        vendorName: vendor.name,
      );
    });
  }

  Future<void> _findProduct() async {
    final vid = _parseHex4(_vidCtrl.text);
    if (vid == null) return;
    final vendorName = _selectedVendor?.vid == vid
        ? _selectedVendor!.name
        : _toHex4(vid);
    final product = await _pickProductForVendor(context, vid, vendorName);
    if (!mounted || product == null) return;
    setState(() {
      _selectedGlobalHit = null;
      _applyDbSelection(
        vid: product.vid,
        pid: product.pid,
        vendorName: _selectedVendor?.vid == vid ? _selectedVendor!.name : null,
        productName: product.name,
      );
    });
  }

  Future<void> _findGlobalProduct() async {
    final hit = await _pickProductGlobal(context);
    if (!mounted || hit == null) return;
    setState(() {
      _selectedGlobalHit = hit;
      _selectedVendor = UsbVendor(vid: hit.vid, name: hit.vendorName);
      _applyDbSelection(
        vid: hit.vid,
        pid: hit.pid,
        vendorName: hit.vendorName,
        productName: hit.productName,
      );
    });
  }

  String _roleLabel(GadgetRoleType role) => switch (role) {
    GadgetRoleType.keyboard => 'Keyboard',
    GadgetRoleType.mouse => 'Mouse',
    GadgetRoleType.composite => 'Keyboard + mouse',
    GadgetRoleType.ctap => 'CTAP HID interface',
    GadgetRoleType.serial => 'Serial (CDC ACM)',
    GadgetRoleType.ccid => 'Smart card (CCID)',
    GadgetRoleType.uvc => 'Video (UVC)',
    GadgetRoleType.empty => 'Empty gadget',
  };
}

// ---------------------------
// Vendor picker: type vendor name, select vendor
// ---------------------------

class _VendorPickerSheet extends StatefulWidget {
  const _VendorPickerSheet({required this.repo});

  final UsbIdsRepository repo;

  @override
  State<_VendorPickerSheet> createState() => _VendorPickerSheetState();
}

class _VendorPickerSheetState extends State<_VendorPickerSheet> {
  final _ctrl = TextEditingController();
  Timer? _debounce;
  Future<List<UsbVendor>>? _future;

  @override
  void initState() {
    super.initState();
    _future = Future.value(const []);
    _ctrl.addListener(_onChanged);
  }

  @override
  void dispose() {
    _debounce?.cancel();
    _ctrl.removeListener(_onChanged);
    _ctrl.dispose();
    super.dispose();
  }

  void _onChanged() {
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 200), () {
      final q = _ctrl.text.trim();
      setState(() {
        _future = q.isEmpty
            ? Future.value(const [])
            : widget.repo.searchVendors(q);
      });
    });
  }

  @override
  Widget build(BuildContext context) {
    return DraggableScrollableSheet(
      expand: false,
      minChildSize: 0.55,
      initialChildSize: 0.85,
      maxChildSize: 0.95,
      builder: (context, scrollController) {
        return Material(
          child: Column(
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 14, 16, 8),
                child: Row(
                  children: [
                    Expanded(
                      child: Text(
                        'Find vendor',
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.pop(context),
                      icon: const Icon(Icons.close),
                      tooltip: 'Close',
                    ),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 10),
                child: TextField(
                  controller: _ctrl,
                  decoration: InputDecoration(
                    prefixIcon: const Icon(Icons.search),
                    hintText: 'Type vendor name (or VID)',
                    border: const OutlineInputBorder(),
                    suffixIcon: _ctrl.text.isEmpty
                        ? null
                        : IconButton(
                            onPressed: () {
                              _ctrl.clear();
                              setState(() => _future = Future.value(const []));
                            },
                            icon: const Icon(Icons.clear),
                          ),
                  ),
                ),
              ),
              Expanded(
                child: FutureBuilder<List<UsbVendor>>(
                  future: _future,
                  builder: (context, snap) {
                    final items = snap.data;
                    if (snap.connectionState == ConnectionState.waiting) {
                      return const Center(child: CircularProgressIndicator());
                    }
                    if (items == null || items.isEmpty) {
                      return const Center(
                        child: Text('Type to search vendors.'),
                      );
                    }
                    return ListView.separated(
                      controller: scrollController,
                      itemCount: items.length,
                      separatorBuilder: (_, __) => const Divider(height: 1),
                      itemBuilder: (context, i) {
                        final v = items[i];
                        final vidHex = widget.repo.fmtVidHex(v.vid);
                        return ListTile(
                          leading: CircleAvatar(
                            child: Text(vidHex.substring(0, 2)),
                          ),
                          title: Text(v.name),
                          subtitle: Text('VID 0x$vidHex  •  ${v.vid}'),
                          onTap: () => Navigator.pop(context, v),
                        );
                      },
                    );
                  },
                ),
              ),
            ],
          ),
        );
      },
    );
  }
}

// ---------------------------
// Product picker scoped to vendor: type product name, pick one -> returns pid
// ---------------------------

class _VendorProductPickerSheet extends StatefulWidget {
  const _VendorProductPickerSheet({
    required this.repo,
    required this.vid,
    required this.vendorName,
  });

  final UsbIdsRepository repo;
  final int vid;
  final String vendorName;

  @override
  State<_VendorProductPickerSheet> createState() =>
      _VendorProductPickerSheetState();
}

class _VendorProductPickerSheetState extends State<_VendorProductPickerSheet> {
  final _ctrl = TextEditingController();
  Timer? _debounce;
  Future<List<UsbProduct>>? _future;

  @override
  void initState() {
    super.initState();
    _future = widget.repo.searchProductsForVendor(vid: widget.vid, query: '');
    _ctrl.addListener(_onChanged);
  }

  @override
  void dispose() {
    _debounce?.cancel();
    _ctrl.removeListener(_onChanged);
    _ctrl.dispose();
    super.dispose();
  }

  void _onChanged() {
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 200), () {
      setState(() {
        _future = widget.repo.searchProductsForVendor(
          vid: widget.vid,
          query: _ctrl.text.trim(),
        );
      });
    });
  }

  @override
  Widget build(BuildContext context) {
    final vidHex = widget.repo.fmtVidHex(widget.vid);

    return DraggableScrollableSheet(
      expand: false,
      minChildSize: 0.55,
      initialChildSize: 0.85,
      maxChildSize: 0.95,
      builder: (context, scrollController) {
        return Material(
          child: Column(
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 14, 16, 6),
                child: Row(
                  children: [
                    Expanded(
                      child: Text(
                        'Find product',
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.pop(context),
                      icon: const Icon(Icons.close),
                      tooltip: 'Close',
                    ),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 10),
                child: Row(
                  children: [
                    const Icon(Icons.factory_outlined, size: 18),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        '${widget.vendorName}  •  VID 0x$vidHex',
                        style: Theme.of(context).textTheme.bodySmall,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 10),
                child: TextField(
                  controller: _ctrl,
                  decoration: InputDecoration(
                    prefixIcon: const Icon(Icons.search),
                    hintText: 'Type product name (or PID)',
                    border: const OutlineInputBorder(),
                    suffixIcon: _ctrl.text.isEmpty
                        ? null
                        : IconButton(
                            onPressed: () {
                              _ctrl.clear();
                              setState(
                                () => _future = widget.repo
                                    .searchProductsForVendor(
                                      vid: widget.vid,
                                      query: '',
                                    ),
                              );
                            },
                            icon: const Icon(Icons.clear),
                          ),
                  ),
                ),
              ),
              Expanded(
                child: FutureBuilder<List<UsbProduct>>(
                  future: _future,
                  builder: (context, snap) {
                    if (!snap.hasData) {
                      return const Center(child: CircularProgressIndicator());
                    }
                    final items = snap.data!;
                    if (items.isEmpty) {
                      return const Center(child: Text('No products found.'));
                    }
                    return ListView.separated(
                      controller: scrollController,
                      itemCount: items.length,
                      separatorBuilder: (_, __) => const Divider(height: 1),
                      itemBuilder: (context, i) {
                        final prod = items[i];
                        final pidHex = widget.repo.fmtPidHex(prod.pid);
                        return ListTile(
                          leading: CircleAvatar(
                            child: Text(pidHex.substring(0, 2)),
                          ),
                          title: Text(prod.name),
                          subtitle: Text('PID 0x$pidHex  •  ${prod.pid}'),
                          onTap: () => Navigator.pop(context, prod),
                        );
                      },
                    );
                  },
                ),
              ),
            ],
          ),
        );
      },
    );
  }
}

// ---------------------------
// Global product search: type product name -> select result -> fills vendor+vid/pid
// ---------------------------

class _GlobalProductPickerSheet extends StatefulWidget {
  const _GlobalProductPickerSheet({required this.repo});

  final UsbIdsRepository repo;

  @override
  State<_GlobalProductPickerSheet> createState() =>
      _GlobalProductPickerSheetState();
}

class _GlobalProductPickerSheetState extends State<_GlobalProductPickerSheet> {
  final _ctrl = TextEditingController();
  Timer? _debounce;
  Future<List<UsbProductHit>>? _future;

  @override
  void initState() {
    super.initState();
    _future = Future.value(const []);
    _ctrl.addListener(_onChanged);
  }

  @override
  void dispose() {
    _debounce?.cancel();
    _ctrl.removeListener(_onChanged);
    _ctrl.dispose();
    super.dispose();
  }

  void _onChanged() {
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 220), () {
      final q = _ctrl.text.trim();
      setState(() {
        _future = q.isEmpty
            ? Future.value(const [])
            : widget.repo.searchProductsGlobal(q);
      });
    });
  }

  @override
  Widget build(BuildContext context) {
    return DraggableScrollableSheet(
      expand: false,
      minChildSize: 0.55,
      initialChildSize: 0.88,
      maxChildSize: 0.95,
      builder: (context, scrollController) {
        return Material(
          child: Column(
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 14, 16, 8),
                child: Row(
                  children: [
                    Expanded(
                      child: Text(
                        'Find product',
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.pop(context),
                      icon: const Icon(Icons.close),
                      tooltip: 'Close',
                    ),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 10),
                child: TextField(
                  controller: _ctrl,
                  decoration: InputDecoration(
                    prefixIcon: const Icon(Icons.search),
                    hintText: 'Type product name (or VID:PID like 1d6b:0104)',
                    border: const OutlineInputBorder(),
                    suffixIcon: _ctrl.text.isEmpty
                        ? null
                        : IconButton(
                            onPressed: () {
                              _ctrl.clear();
                              setState(() => _future = Future.value(const []));
                            },
                            icon: const Icon(Icons.clear),
                          ),
                  ),
                ),
              ),
              Expanded(
                child: FutureBuilder<List<UsbProductHit>>(
                  future: _future,
                  builder: (context, snap) {
                    final items = snap.data;
                    if (snap.connectionState == ConnectionState.waiting) {
                      return const Center(child: CircularProgressIndicator());
                    }
                    if (items == null || items.isEmpty) {
                      return const Center(
                        child: Text('Type to search products.'),
                      );
                    }
                    return ListView.separated(
                      controller: scrollController,
                      itemCount: items.length,
                      separatorBuilder: (_, __) => const Divider(height: 1),
                      itemBuilder: (context, i) {
                        final hit = items[i];
                        final vidHex = widget.repo.fmtVidHex(hit.vid);
                        final pidHex = widget.repo.fmtPidHex(hit.pid);
                        return ListTile(
                          leading: const Icon(Icons.usb_outlined),
                          title: Text(
                            hit.productName,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                          subtitle: Text(
                            '${hit.vendorName}  •  VID 0x$vidHex  •  PID 0x$pidHex',
                          ),
                          onTap: () => Navigator.pop(context, hit),
                        );
                      },
                    );
                  },
                ),
              ),
            ],
          ),
        );
      },
    );
  }
}
