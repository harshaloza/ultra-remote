import 'dart:io';
import 'dart:math';

/// What became of a new secret.
enum GateChange {
  /// The web gate lets the new secret in, and the old one no more.
  done,

  /// The web gate still lets the old secret in. An older version only reads
  /// its file when it starts.
  oldStillWorks,

  /// Nobody gets in: the web gate doesn't run, or uses another file.
  noAnswer,
}

/// The secret of this PC's web gate (web-gate/ in this repository). Whoever has
/// it reaches the user's server from the internet, so a new one shuts out every
/// phone that has the old one.
class WebGate {
  /// Where the gate keeps the secret.
  final File file;
  final int port;

  WebGate(String path, {this.port = 21120}) : file = File(path);

  static final _secret = RegExp(r'^[0-9a-f]{64}$');

  static String newSecret() {
    final random = Random.secure();
    return List.generate(
      32,
      (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0'),
    ).join();
  }

  /// Puts [secret] in the gate's file, whole or not at all. Refuses when the
  /// file holds anything but a secret, because the path may be wrong.
  Future<void> write(String secret) async {
    final old = await file.length() <= 100 ? await file.readAsString() : '';
    if (!_secret.hasMatch(old.trim())) {
      throw FileSystemException("This isn't the web gate's file", file.path);
    }
    final fresh = File('${file.path}.new');
    try {
      await fresh.writeAsString(secret, flush: true);
      for (var again = 5; ; again--) {
        try {
          await fresh.rename(file.path);
          return;
        } on FileSystemException {
          // The gate may be reading it just now.
          if (again == 0) rethrow;
          await Future.delayed(const Duration(milliseconds: 100));
        }
      }
    } catch (_) {
      if (await fresh.exists()) await fresh.delete();
      rethrow;
    }
  }

  /// Asks the gate itself, for up to [patience].
  Future<GateChange> check({
    required String old,
    required String fresh,
    Duration patience = const Duration(seconds: 5),
  }) async {
    final time = Stopwatch()..start();
    while (true) {
      final oldWorks = await _letsIn(old);
      if (!oldWorks && await _letsIn(fresh)) return GateChange.done;
      if (time.elapsed >= patience) {
        return oldWorks ? GateChange.oldStillWorks : GateChange.noAnswer;
      }
      await Future.delayed(const Duration(milliseconds: 300));
    }
  }

  Future<bool> _letsIn(String secret) async {
    if (!_secret.hasMatch(secret)) return false;
    Socket? gate;
    try {
      gate = await Socket.connect(
        InternetAddress.loopbackIPv4,
        port,
        timeout: const Duration(seconds: 2),
      );
      gate.add([
        ...'URG1i'.codeUnits,
        for (var i = 0; i < 64; i += 2)
          int.parse(secret.substring(i, i + 2), radix: 16),
      ]);
      final answer = await gate.first.timeout(const Duration(seconds: 2));
      return answer.first == 'K'.codeUnitAt(0);
    } catch (_) {
      return false;
    } finally {
      gate?.destroy();
    }
  }
}
