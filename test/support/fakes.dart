import 'dart:async';

import 'package:GadgetFS/core/backend/gadget_backend.dart';
import 'package:GadgetFS/core/models/gadget_profile.dart';
import 'package:GadgetFS/core/models/gadget_status.dart';
import 'package:GadgetFS/core/storage/profile_store.dart';

class MemoryProfileStore extends ProfileStore {
  List<GadgetProfile> profiles;
  bool failSave = false;
  Future<void>? saveGate;
  Future<void>? loadGate;
  Object? loadFailure;
  MemoryProfileStore(this.profiles);

  @override
  Future<List<GadgetProfile>> loadProfiles() async {
    await loadGate;
    if (loadFailure != null) throw loadFailure!;
    return List.of(profiles);
  }

  @override
  Future<void> saveProfiles(List<GadgetProfile> next) async {
    await saveGate;
    if (failSave) throw StateError('disk full');
    profiles = List.of(next);
  }
}

class FakeBackend implements GadgetBackend {
  GadgetStatus status;
  final events = StreamController<GadgetStatus>.broadcast(sync: true);
  final texts = <(String, int)>[];
  final keys = <String>[];
  final mouse = <({int dx, int dy, int wheel, int buttons})>[];
  final clearedBootProfiles = <String?>[];
  Future<void>? textGate;
  Future<void>? mouseGate;
  Future<void>? activateGate;
  Object? textFailure;
  Object? activateFailure;
  Object? mouseFailure;
  int activations = 0;
  int disarms = 0;
  int cancellations = 0;

  FakeBackend({GadgetStatus? initial}) : status = initial ?? readyStatus;

  static const readyStatus = GadgetStatus(
    rootAvailable: true,
    supportAvailable: true,
    udcList: ['fixture'],
    state: 'IDLE',
    activeProfileId: null,
    message: null,
  );

  void emit(GadgetStatus value) {
    status = value;
    events.add(value);
  }

  @override
  Future<GadgetStatus> getStatus() async => status;
  @override
  Future<GadgetStatus> refreshStatus() async => status;
  @override
  Future<Map<String, dynamic>> getDiagnostics() async => {};
  @override
  Stream<GadgetStatus> statusStream() async* {
    yield status;
    yield* events.stream;
  }

  @override
  Stream<LogLine> logStream() => const Stream.empty();
  @override
  Future<bool> hasRoot() async => status.rootAvailable;
  @override
  Future<bool> isSupported() async => status.supportAvailable;
  @override
  Future<List<String>> listUdcs() async => status.udcList;

  @override
  Future<void> activateProfile(GadgetProfile profile) async {
    activations++;
    await activateGate;
    if (activateFailure != null) throw activateFailure!;
    emit(
      GadgetStatus(
        rootAvailable: true,
        supportAvailable: true,
        udcList: ['fixture'],
        state: 'ACTIVE',
        activeProfileId: profile.id,
        message: null,
      ),
    );
  }

  @override
  Future<void> deactivate() async {
    disarms++;
    emit(readyStatus);
  }

  @override
  Future<void> panicStop() => deactivate();

  @override
  Future<void> testKeyboardText(String text, {int layout = 0}) async {
    texts.add((text, layout));
    await textGate;
    if (textFailure != null) throw textFailure!;
  }

  @override
  Future<void> testKeyboardKey(String key) async {
    keys.add(key);
  }

  @override
  Future<void> cancelKeyboardInput() async {
    cancellations++;
  }

  @override
  Future<void> testCtrlAltDel() async {
    keys.add('CTRL_ALT_DEL');
  }

  @override
  Future<void> testMouseMove({
    required int dx,
    required int dy,
    int wheel = 0,
    int buttons = 0,
  }) async {
    mouse.add((dx: dx, dy: dy, wheel: wheel, buttons: buttons));
    await mouseGate;
    if (mouseFailure != null) throw mouseFailure!;
  }

  @override
  Future<bool> addFunction(String gadgetDir, String functionType) async =>
      false;
  @override
  Future<bool> removeFunction(String gadgetDir, String functionName) async =>
      false;
  @override
  Future<void> setBootProfile(Map<String, dynamic> profileJson) async {}
  @override
  Future<void> clearBootProfile({String? profileId}) async {
    clearedBootProfiles.add(profileId);
  }
}

GadgetProfile keyboardProfile({bool autoArm = false}) => GadgetProfile.create(
  name: 'Keyboard',
  roleType: GadgetRoleType.keyboard,
).copyWith(id: 'keyboard-fixture', activateOnOpen: autoArm, keyboardLayout: 12);
