import 'dart:io';

import 'package:flutter_hbb/common/web_gate.dart';
import 'package:flutter_test/flutter_test.dart';

/// A gate like the real one: it answers `K` to the secrets it lets in.
Future<ServerSocket> gate(bool Function(String secret) letsIn) async {
  final server = await ServerSocket.bind(InternetAddress.loopbackIPv4, 0);
  server.listen((phone) {
    final hello = <int>[];
    phone.listen((bytes) {
      hello.addAll(bytes);
      if (hello.length < 37) return;
      final secret = hello
          .skip(5)
          .map((b) => b.toRadixString(16).padLeft(2, '0'))
          .join();
      if (String.fromCharCodes(hello.take(5)) == 'URG1i' && letsIn(secret)) {
        phone.write('K');
      } else {
        phone.destroy();
      }
    }, onError: (_) {});
  });
  return server;
}

void main() {
  final old = 'ab' * 32, fresh = 'cd' * 32;
  const soon = Duration(milliseconds: 700);

  test('a new secret is long and never the same', () {
    final all = List.generate(50, (_) => WebGate.newSecret());
    expect(all.every(RegExp(r'^[0-9a-f]{64}$').hasMatch), true);
    expect(all.toSet().length, 50);
  });

  test('only a file with a secret is replaced', () async {
    final folder = await Directory.systemTemp.createTemp('web-gate');
    try {
      final file = File('${folder.path}/web-gate.secret');
      final it = WebGate(file.path);
      await expectLater(it.write(fresh), throwsA(isA<FileSystemException>()));
      expect(await file.exists(), false);

      for (final other in ['', 'something else', 'ab' * 1000]) {
        await file.writeAsString(other);
        await expectLater(it.write(fresh), throwsA(isA<FileSystemException>()));
        expect(await file.readAsString(), other);
      }

      await file.writeAsString('$old\r\n');
      await it.write(fresh);
      expect(await file.readAsString(), fresh);
      expect(await folder.list().length, 1);
    } finally {
      await folder.delete(recursive: true);
    }
  });

  test('the gate itself is asked', () async {
    Future<GateChange> ask(bool Function(String) letsIn) async {
      final server = await gate(letsIn);
      final answer = await WebGate(
        'unused',
        port: server.port,
      ).check(old: old, fresh: fresh, patience: soon);
      await server.close();
      return answer;
    }

    expect(await ask((s) => s == fresh), GateChange.done);
    expect(await ask((s) => s == old), GateChange.oldStillWorks);
    expect(await ask((s) => true), GateChange.oldStillWorks);
    expect(await ask((s) => false), GateChange.noAnswer);

    // It takes a moment to notice.
    final time = Stopwatch()..start();
    expect(
      await ask((s) => s == (time.elapsedMilliseconds < 300 ? old : fresh)),
      GateChange.done,
    );
  });

  test('no gate at all', () async {
    final server = await gate((_) => true);
    final port = server.port;
    await server.close();
    expect(
      await WebGate(
        'unused',
        port: port,
      ).check(old: old, fresh: fresh, patience: soon),
      GateChange.noAnswer,
    );
  });
}
