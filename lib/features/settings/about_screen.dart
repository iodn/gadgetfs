import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';
import 'package:flutter/services.dart';
import 'package:package_info_plus/package_info_plus.dart';
import 'package:url_launcher/url_launcher.dart';

class AboutScreen extends StatefulWidget {
  final String repoUrl;
  final String issuesUrl;
  final String liberapayUrl;

  const AboutScreen({
    super.key,
    required this.repoUrl,
    required this.issuesUrl,
    required this.liberapayUrl,
  });

  @override
  State<AboutScreen> createState() => _AboutScreenState();
}

class _AboutScreenState extends State<AboutScreen> {
  late final Future<PackageInfo?> _info = _loadInfo();

  Future<PackageInfo?> _loadInfo() async {
    try {
      return await PackageInfo.fromPlatform();
    } catch (_) {
      return null;
    }
  }

  Future<void> _open(String url) async {
    try {
      if (await launchUrl(Uri.parse(url), mode: LaunchMode.externalApplication))
        return;
    } catch (_) {}
    if (mounted) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text('Could not open link.')));
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('About')),
    body: SafeArea(
      child: FutureBuilder<PackageInfo?>(
        future: _info,
        builder: (context, snapshot) {
          final info = snapshot.data;
          final version = info == null
              ? 'Version unavailable'
              : '${info.version}+${info.buildNumber}';
          return ListView(
            padding: const EdgeInsets.symmetric(vertical: 16),
            children: [
              Image.asset(
                'assets/images/logo.png',
                height: 72,
                width: 72,
                semanticLabel: 'GadgetFS',
              ),
              const SizedBox(height: 12),
              Text(
                'GadgetFS',
                textAlign: TextAlign.center,
                style: Theme.of(context).textTheme.titleLarge,
              ),
              Text(version, textAlign: TextAlign.center),
              const SizedBox(height: 24),
              ListTile(
                leading: const Icon(Icons.code),
                title: const Text('Source code'),
                trailing: const Icon(Icons.open_in_new),
                onTap: () => _open(widget.repoUrl),
              ),
              ListTile(
                leading: const Icon(Icons.bug_report_outlined),
                title: const Text('Report an issue'),
                trailing: const Icon(Icons.open_in_new),
                onTap: () => _open(widget.issuesUrl),
              ),
              ListTile(
                leading: const Icon(Icons.description_outlined),
                title: const Text('Open-source licenses'),
                trailing: const Icon(Icons.chevron_right),
                onTap: () =>
                    context.push('/settings/about/licenses', extra: version),
              ),
              ListTile(
                leading: const Icon(Icons.copy_outlined),
                title: const Text('Copy build details'),
                enabled: info != null,
                onTap: () async {
                  await Clipboard.setData(
                    ClipboardData(
                      text:
                          'GadgetFS $version\n${info!.packageName}\n${widget.repoUrl}',
                    ),
                  );
                  if (context.mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(content: Text('Build details copied')),
                    );
                  }
                },
              ),
              const Divider(),
              ExpansionTile(
                leading: const Icon(Icons.apps_outlined),
                title: const Text('Other KaijinLab apps'),
                children: [
                  for (final entry in const {
                    'TapDucky': 'tap-ducky',
                    'HIDWiggle': 'hid-wiggle',
                    'USBDevInfo': 'android-usb-device-info',
                    'IR Blaster': 'android-ir-blaster',
                  }.entries)
                    ListTile(
                      title: Text(entry.key),
                      trailing: const Icon(Icons.open_in_new),
                      onTap: () =>
                          _open('https://github.com/iodn/${entry.value}'),
                    ),
                ],
              ),
            ],
          );
        },
      ),
    ),
  );
}
