enum RoleType {
  mouse,
  keyboard,
  composite,
  ctap,
  serial,
  ccid,
  uvc,
  empty,
}

extension RoleTypeX on RoleType {
  String get label {
    switch (this) {
      case RoleType.mouse:
        return 'Mouse';
      case RoleType.keyboard:
        return 'Keyboard';
      case RoleType.composite:
        return 'Composite (Keyboard + Mouse)';
      case RoleType.ctap:
        return 'CTAP (FIDO Authenticator)';
      case RoleType.serial:
        return 'Serial (CDC ACM)';
      case RoleType.ccid:
        return 'CCID (Smart Card)';
      case RoleType.uvc:
        return 'UVC (Webcam)';
      case RoleType.empty:
        return 'Empty (Base Gadget)';
    }
  }

  String get id => name;

  static RoleType fromId(String id) {
    return RoleType.values.firstWhere(
      (e) => e.name == id,
      orElse: () => RoleType.mouse,
    );
  }
}
