import 'dart:convert';

import 'package:uuid/uuid.dart';
import 'keyboard_layouts.dart';

enum GadgetRoleType {
  mouse,
  keyboard,
  composite,
  ctap,
  serial,
  ccid,
  uvc,
  empty,
}

String gadgetRoleTypeToString(GadgetRoleType t) => switch (t) {
  GadgetRoleType.mouse => 'mouse',
  GadgetRoleType.keyboard => 'keyboard',
  GadgetRoleType.composite => 'composite',
  GadgetRoleType.ctap => 'ctap',
  GadgetRoleType.serial => 'serial',
  GadgetRoleType.ccid => 'ccid',
  GadgetRoleType.uvc => 'uvc',
  GadgetRoleType.empty => 'empty',
};

GadgetRoleType gadgetRoleTypeFromString(String s) =>
    switch (s.trim().toLowerCase()) {
      'mouse' => GadgetRoleType.mouse,
      'keyboard' => GadgetRoleType.keyboard,
      'composite' => GadgetRoleType.composite,
      'ctap' => GadgetRoleType.ctap,
      'serial' => GadgetRoleType.serial,
      'ccid' => GadgetRoleType.ccid,
      'uvc' => GadgetRoleType.uvc,
      'empty' => GadgetRoleType.empty,
      _ => throw FormatException('Unknown USB role: $s'),
    };

class GadgetProfile {
  final String id;
  final String name;
  final String description;
  final GadgetRoleType roleType;

  /// USB identification (optional, defaults reasonable for Linux gadget).
  final int vendorId;
  final int productId;
  final String manufacturer;
  final String product;
  final String serialNumber;

  final bool activateOnOpen;
  final bool createAtBoot;
  final bool activateAtBoot;
  final int keyboardLayout;

  const GadgetProfile({
    required this.id,
    required this.name,
    required this.description,
    required this.roleType,
    required this.vendorId,
    required this.productId,
    required this.manufacturer,
    required this.product,
    required this.serialNumber,
    required this.activateOnOpen,
    this.createAtBoot = false,
    this.activateAtBoot = false,
    this.keyboardLayout = 0,
  });

  factory GadgetProfile.create({
    required String name,
    required GadgetRoleType roleType,
    String description = '',
    bool createAtBoot = false,
    bool activateAtBoot = false,
  }) {
    const uuid = Uuid();
    return GadgetProfile(
      id: uuid.v4(),
      name: name.trim().isEmpty ? 'New Profile' : name.trim(),
      description: description,
      roleType: roleType,
      vendorId: 0x1d6b,
      productId: 0x0104,
      manufacturer: 'KaijinLab',
      product: 'GadgetFS',
      serialNumber: '0001',
      activateOnOpen: false,
      createAtBoot: createAtBoot,
      activateAtBoot: activateAtBoot,
    );
  }

  GadgetProfile copyWith({
    String? id,
    String? name,
    String? description,
    GadgetRoleType? roleType,
    int? vendorId,
    int? productId,
    String? manufacturer,
    String? product,
    String? serialNumber,
    bool? activateOnOpen,
    bool? createAtBoot,
    bool? activateAtBoot,
    int? keyboardLayout,
  }) {
    return GadgetProfile(
      id: id ?? this.id,
      name: name ?? this.name,
      description: description ?? this.description,
      roleType: roleType ?? this.roleType,
      vendorId: vendorId ?? this.vendorId,
      productId: productId ?? this.productId,
      manufacturer: manufacturer ?? this.manufacturer,
      product: product ?? this.product,
      serialNumber: serialNumber ?? this.serialNumber,
      activateOnOpen: activateOnOpen ?? this.activateOnOpen,
      createAtBoot: createAtBoot ?? this.createAtBoot,
      activateAtBoot: activateAtBoot ?? this.activateAtBoot,
      keyboardLayout: keyboardLayout ?? this.keyboardLayout,
    );
  }

  Map<String, dynamic> toJson() => {
    'id': id,
    'name': name,
    'description': description,
    'roleType': gadgetRoleTypeToString(roleType),
    'vendorId': vendorId,
    'productId': productId,
    'manufacturer': manufacturer,
    'product': product,
    'serialNumber': serialNumber,
    'activateOnOpen': activateOnOpen,
    'createAtBoot': createAtBoot,
    'activateAtBoot': activateAtBoot,
    'keyboardLayout': keyboardLayout,
  };

  factory GadgetProfile.fromJson(Map<String, dynamic> json) {
    final layout = (json['keyboardLayout'] as num?)?.toInt() ?? 0;
    return GadgetProfile(
      id: json['id'] as String,
      name: json['name'] as String? ?? '',
      description: json['description'] as String? ?? '',
      roleType: gadgetRoleTypeFromString(
        json['roleType'] as String? ?? 'mouse',
      ),
      vendorId: (json['vendorId'] as num?)?.toInt() ?? 0x1d6b,
      productId: (json['productId'] as num?)?.toInt() ?? 0x0104,
      manufacturer: json['manufacturer'] as String? ?? 'GadgetFS',
      product: json['product'] as String? ?? 'Gadget',
      serialNumber: json['serialNumber'] as String? ?? '0001',
      activateOnOpen: json['activateOnOpen'] as bool? ?? false,
      createAtBoot: json['createAtBoot'] as bool? ?? false,
      activateAtBoot: json['activateAtBoot'] as bool? ?? false,
      keyboardLayout: keyboardLayouts.containsKey(layout) ? layout : 0,
    );
  }

  /// Backwards-compatible shortcut used by the older profile editor screen.
  factory GadgetProfile.defaults({required String id}) {
    return GadgetProfile.create(
      name: 'New Profile',
      roleType: GadgetRoleType.mouse,
    ).copyWith(id: id);
  }

  static List<GadgetProfile> decodeList(String raw) {
    final list = (jsonDecode(raw) as List).cast<Map<String, dynamic>>();
    final profiles = list.map(GadgetProfile.fromJson).toList(growable: false);
    final ids = <String>{};
    for (final profile in profiles) {
      if (profile.id.isEmpty || !ids.add(profile.id)) {
        throw const FormatException('Profile IDs must be nonempty and unique.');
      }
    }
    return profiles;
  }

  static String encodeList(List<GadgetProfile> profiles) {
    return jsonEncode(profiles.map((p) => p.toJson()).toList(growable: false));
  }
}
