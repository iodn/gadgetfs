import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart'; // <-- StateNotifier/StateNotifierProvider moved here in Riverpod 3
import 'package:shared_preferences/shared_preferences.dart';

import '../models/gadget_profile.dart';
import 'profile_store.dart';

final profileStoreProvider = Provider<ProfileStore>((ref) => ProfileStore());

class ProfilesController extends AsyncNotifier<List<GadgetProfile>> {
  Future<void> _pending = Future<void>.value();

  @override
  Future<List<GadgetProfile>> build() async {
    final store = ref.read(profileStoreProvider);
    return store.loadProfiles();
  }

  Future<void> upsert(GadgetProfile profile) => _update(
    (current) => <GadgetProfile>[
      for (final p in current)
        if (p.id != profile.id) p,
      profile,
    ]..sort((a, b) => a.name.toLowerCase().compareTo(b.name.toLowerCase())),
  );

  Future<void> delete(String id) => _update(
    (current) => current.where((p) => p.id != id).toList(growable: false),
  );

  Future<void> _update(
    List<GadgetProfile> Function(List<GadgetProfile>) transform,
  ) {
    final operation = _pending.then((_) async {
      final current = state.value ?? await future;
      final next = transform(current);
      await ref.read(profileStoreProvider).saveProfiles(next);
      if (ref.mounted) state = AsyncData(next);
    });
    _pending = operation.catchError((Object _) {});
    return operation;
  }

  Future<GadgetProfile?> byId(String id) async {
    final List<GadgetProfile> current = state.value ?? await future;

    for (final p in current) {
      if (p.id == id) return p;
    }
    return null;
  }
}

final profilesProvider =
    AsyncNotifierProvider<ProfilesController, List<GadgetProfile>>(
      ProfilesController.new,
    );

// Riverpod 3: StateNotifierProvider is legacy (imported from legacy.dart)
final selectedProfileIdProvider =
    StateNotifierProvider<SelectedProfileIdController, String?>(
      (ref) => SelectedProfileIdController(ref),
    );

class SelectedProfileIdController extends StateNotifier<String?> {
  SelectedProfileIdController(this.ref) : super(null) {
    ready = _init();
  }

  final Ref ref;
  late final Future<void> ready;
  static const String _key = 'selectedProfileId';

  Future<void> _init() async {
    final sp = await SharedPreferences.getInstance();
    if (mounted) state = sp.getString(_key);
  }

  Future<void> setSelected(String? id) async {
    await ready;
    final sp = await SharedPreferences.getInstance();
    final saved = id == null
        ? await sp.remove(_key)
        : await sp.setString(_key, id);
    if (!saved) throw StateError('Could not save the selected profile.');
    if (mounted) state = id;
  }
}
