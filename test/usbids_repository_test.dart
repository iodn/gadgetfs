import 'dart:async';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sqflite/sqflite.dart';

import 'package:GadgetFS/core/usbids/usbids_repository.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.tekartik.sqflite');
  late Directory directory;
  late int existsCalls;
  late int openCalls;
  Future<void>? openGate;
  bool failOpen = false;
  bool exists = true;

  setUpAll(() => databaseFactory = databaseFactorySqflitePlugin);
  tearDownAll(() => databaseFactory = null);

  setUp(() async {
    directory = await Directory.systemTemp.createTemp('gadgetfs-usbids-');
    existsCalls = 0;
    openCalls = 0;
    openGate = null;
    failOpen = false;
    exists = true;
    await databaseFactory.setDatabasesPath(directory.path);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          switch (call.method) {
            case 'databaseExists':
              existsCalls++;
              return exists;
            case 'openDatabase':
              openCalls++;
              if (failOpen) throw PlatformException(code: 'open_failed');
              await openGate;
              return openCalls;
            case 'query':
              return <Map<String, Object?>>[];
            case 'closeDatabase':
              return null;
            default:
              throw StateError('Unexpected SQLite call: ${call.method}');
          }
        });
  });

  tearDown(() async {
    await directory.delete(recursive: true);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('concurrent first searches share database initialization', () async {
    final gate = Completer<void>();
    openGate = gate.future;
    final repository = UsbIdsRepository();
    final first = repository.searchVendors('first');
    final second = repository.searchVendors('second');
    gate.complete();
    await Future.wait([first, second]);
    expect(existsCalls, 1);
    expect(openCalls, 1);
  });

  test('failed initialization can be retried', () async {
    final repository = UsbIdsRepository();
    failOpen = true;
    await expectLater(repository.searchVendors('first'), throwsA(anything));
    failOpen = false;
    expect(await repository.searchVendors('retry'), isEmpty);
    expect(openCalls, 2);
  });

  test('failed staging preserves an existing database', () async {
    exists = false;
    final repository = UsbIdsRepository();
    final file = File('${directory.path}/${UsbIdsRepository.dbFileName}');
    await file.writeAsBytes([1, 2, 3]);
    await Directory('${file.path}.tmp').create();
    await expectLater(
      repository.searchVendors('test'),
      throwsA(isA<FileSystemException>()),
    );
    expect(await file.readAsBytes(), [1, 2, 3]);
    expect(openCalls, 0);
    await Directory('${file.path}.tmp').delete();
    expect(await repository.searchVendors('retry'), isEmpty);
    final asset = await rootBundle.load(UsbIdsRepository.assetPath);
    final copied = await file.readAsBytes();
    expect(copied.length, asset.lengthInBytes);
    expect(copied.take(16), asset.buffer.asUint8List(asset.offsetInBytes, 16));
    expect(await File('${file.path}.tmp').exists(), isFalse);
    expect(openCalls, 1);
  });
}
