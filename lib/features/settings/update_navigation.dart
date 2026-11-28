import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'app_updates_screen.dart';

class UpdateNavigation extends StatefulWidget {
  final Widget child;
  final VoidCallback onOpen;
  const UpdateNavigation({
    super.key,
    required this.child,
    required this.onOpen,
  });
  @override
  State<UpdateNavigation> createState() => _UpdateNavigationState();
}

class _UpdateNavigationState extends State<UpdateNavigation>
    with WidgetsBindingObserver {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    appUpdatesChannel.setMethodCallHandler((call) async {
      if (call.method == 'openUpdates') await _takeNavigation();
    });
    WidgetsBinding.instance.addPostFrameCallback((_) => _takeNavigation());
  }

  Future<void> _takeNavigation() async {
    try {
      final requested = await appUpdatesChannel.invokeMethod<bool>(
        'takeNavigation',
      );
      if (requested == true && mounted) widget.onOpen();
    } on MissingPluginException {
      // The updater is Android-only.
    } on PlatformException {
      // Navigation must not interrupt startup if the channel is unavailable.
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) _takeNavigation();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    appUpdatesChannel.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
