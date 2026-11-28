import 'dart:io';

import 'package:path_provider/path_provider.dart';

import '../models/gadget_profile.dart';

class ProfileStore {
  static const _fileName = 'profiles.json';

  Future<File> _file() async {
    final dir = await getApplicationDocumentsDirectory();
    return File('${dir.path}/$_fileName');
  }

  Future<List<GadgetProfile>> loadProfiles() async {
    final f = await _file();
    if (!await f.exists()) {
      final defaults = _defaultProfiles();
      await saveProfiles(defaults);
      return defaults;
    }
    final raw = await f.readAsString();
    if (raw.trim().isEmpty)
      throw const FormatException('The profiles file is empty.');
    return GadgetProfile.decodeList(raw);
  }

  Future<void> saveProfiles(List<GadgetProfile> profiles) async {
    final f = await _file();
    final staged = File('${f.path}.tmp');
    await staged.writeAsString(GadgetProfile.encodeList(profiles), flush: true);
    await staged.rename(f.path);
  }

  List<GadgetProfile> _defaultProfiles() {
    return [
      GadgetProfile.create(
        name: 'Mouse',
        roleType: GadgetRoleType.mouse,
        description: 'Boot mouse (relative)',
      ),
      GadgetProfile.create(
        name: 'Keyboard',
        roleType: GadgetRoleType.keyboard,
        description: 'Boot keyboard',
      ),
      GadgetProfile.create(
        name: 'Composite',
        roleType: GadgetRoleType.composite,
        description: 'Keyboard + mouse',
      ),
      GadgetProfile.create(
        name: 'CTAP',
        roleType: GadgetRoleType.ctap,
        description: 'FIDO U2F/CTAP authenticator',
      ),
      GadgetProfile.create(
        name: 'Serial',
        roleType: GadgetRoleType.serial,
        description: 'CDC ACM serial port',
      ),
      GadgetProfile.create(
        name: 'CCID',
        roleType: GadgetRoleType.ccid,
        description: 'Smart card reader',
      ),
      GadgetProfile.create(
        name: 'UVC',
        roleType: GadgetRoleType.uvc,
        description: 'USB video class webcam',
      ),
      GadgetProfile.create(
        name: 'Empty',
        roleType: GadgetRoleType.empty,
        description: 'Base gadget, no functions',
      ),
    ];
  }
}
