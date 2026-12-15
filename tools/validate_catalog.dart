// Validates core/data/catalog.json so a bad edit is caught before Rust/Android builds.
// Run:  dart run tools/validate_catalog.dart
import 'dart:convert';
import 'dart:io';

final RegExp hexColor = RegExp(r'^#[0-9A-Fa-f]{6}$');
int errors = 0;

void fail(String msg) {
  errors++;
  stderr.writeln('✘ $msg');
}

void checkUnique(String name, List<dynamic> items) {
  final seen = <String>{};
  for (final it in items) {
    final id = (it as Map<String, dynamic>)['id'] as String;
    if (!seen.add(id)) fail('$name: duplicate id "$id"');
  }
}

void main(List<String> args) {
  final file = File(args.isNotEmpty ? args[0] : 'core/data/catalog.json');
  if (!file.existsSync()) {
    stderr.writeln('catalog not found: ${file.path}');
    exit(2);
  }
  final data = jsonDecode(file.readAsStringSync()) as Map<String, dynamic>;

  for (final key in ['themes', 'palettes', 'frames', 'login', 'town', 'daily', 'weekly', 'monthly', 'milestones']) {
    if (data[key] is! List || (data[key] as List).isEmpty) fail('missing or empty list: $key');
  }

  final themes = data['themes'] as List<dynamic>;
  checkUnique('themes', themes);
  for (final t in themes) {
    final m = t as Map<String, dynamic>;
    final tiles = m['tiles'] as List<dynamic>;
    if (tiles.length != 5) fail('theme ${m['id']}: needs exactly 5 tiles, has ${tiles.length}');
    for (final k in ['pageBg', 'surfaceBg', 'accentBg', 'cellLight', 'cellAlt']) {
      if (!hexColor.hasMatch('${m[k]}')) fail('theme ${m['id']}: bad color for $k = ${m[k]}');
    }
  }
  if (!themes.any((t) => (t as Map<String, dynamic>)['id'] == 'hinoki')) fail('default theme "hinoki" missing');

  checkUnique('palettes', data['palettes'] as List<dynamic>);
  checkUnique('frames', data['frames'] as List<dynamic>);
  checkUnique('tasks', [...(data['daily'] as List<dynamic>), ...(data['weekly'] as List<dynamic>), ...(data['monthly'] as List<dynamic>)]);

  final login = data['login'] as List<dynamic>;
  if (login.length != 7) fail('login calendar must have 7 days, has ${login.length}');

  for (final b in data['town'] as List<dynamic>) {
    final m = b as Map<String, dynamic>;
    final costs = (m['upgradeCosts'] as List<dynamic>).cast<int>();
    if (costs.length != m['maxLevel']) fail('building ${m['id']}: upgradeCosts length != maxLevel');
    for (var i = 1; i < costs.length; i++) {
      if (costs[i] <= costs[i - 1]) fail('building ${m['id']}: costs must increase');
    }
  }

  final pieces = jsonDecode(File(file.parent.path + '/pieces.json').readAsStringSync()) as List<dynamic>;
  checkUnique('pieces', pieces);

  if (errors > 0) {
    stderr.writeln('\n$errors problem(s) found.');
    exit(1);
  }
  stdout.writeln('✔ catalog OK: ${themes.length} themes, ${(data['palettes'] as List).length} palettes, '
      '${(data['frames'] as List).length} frames, ${pieces.length} piece shapes');
}
