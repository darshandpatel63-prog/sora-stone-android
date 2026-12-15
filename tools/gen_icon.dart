// Pure-Dart app icon generator (no packages). Draws the Sora Stone logo – three stacked zen
// stones – with anti-aliasing and writes PNG files.
// Run:  dart run tools/gen_icon.dart store
import 'dart:io';
import 'dart:math' as math;
import 'dart:typed_data';

class Layer {
  final double cx, cy, hw, hh, r;
  final int color;
  const Layer(this.cx, this.cy, this.hw, this.hh, this.r, this.color);
}

// Coordinates are in the same 108-unit grid as the Android adaptive-icon vector.
const List<Layer> layers = [
  Layer(54, 88, 30, 3, 3, 0x22000000),
  Layer(54, 75, 34, 11, 8, 0x2F5D50),
  Layer(54, 69, 30, 3, 3, 0x589081),
  Layer(54, 57, 25, 11, 7, 0xC26D4F),
  Layer(54, 51, 21, 3, 3, 0xDA886A),
  Layer(54, 38, 17, 8, 6, 0xC9963B),
  Layer(54, 34, 13, 2.2, 2, 0xE0B25B),
];

double sdRoundRect(double px, double py, Layer l) {
  final qx = (px - l.cx).abs() - (l.hw - l.r);
  final qy = (py - l.cy).abs() - (l.hh - l.r);
  final ox = math.max(qx, 0.0);
  final oy = math.max(qy, 0.0);
  return math.sqrt(ox * ox + oy * oy) + math.min(math.max(qx, qy), 0.0) - l.r;
}

double sdCircle(double px, double py, double cx, double cy, double r) {
  final dx = px - cx;
  final dy = py - cy;
  return math.sqrt(dx * dx + dy * dy) - r;
}

Uint8List render(int size, {required bool round}) {
  final out = Uint8List(size * size * 3);
  final scale = 108.0 / size;
  const ss = 3; // supersampling per axis
  const bg = [0xF4, 0xF1, 0xEA];
  for (var y = 0; y < size; y++) {
    for (var x = 0; x < size; x++) {
      var r = 0.0, g = 0.0, b = 0.0;
      for (var sy = 0; sy < ss; sy++) {
        for (var sx = 0; sx < ss; sx++) {
          final px = (x + (sx + 0.5) / ss) * scale;
          final py = (y + (sy + 0.5) / ss) * scale;
          var cr = bg[0].toDouble(), cg = bg[1].toDouble(), cb = bg[2].toDouble();
          for (final l in layers) {
            final cov = (0.5 - sdRoundRect(px, py, l) / scale).clamp(0.0, 1.0);
            if (cov <= 0) continue;
            final a = ((l.color >> 24) & 0xFF) == 0 ? 1.0 : ((l.color >> 24) & 0xFF) / 255.0;
            final cr2 = ((l.color >> 16) & 0xFF).toDouble();
            final cg2 = ((l.color >> 8) & 0xFF).toDouble();
            final cb2 = (l.color & 0xFF).toDouble();
            final k = cov * a;
            cr = cr * (1 - k) + cr2 * k;
            cg = cg * (1 - k) + cg2 * k;
            cb = cb * (1 - k) + cb2 * k;
          }
          // blossom on top: 5 petals + gold core
          for (var i = 0; i < 5; i++) {
            final ang = i * 2 * math.pi / 5 - math.pi / 2;
            final cov = (0.5 - sdCircle(px, py, 54 + math.cos(ang) * 6, 17 + math.sin(ang) * 6, 5) / scale).clamp(0.0, 1.0);
            cr = cr * (1 - cov) + 0xF9 * cov;
            cg = cg * (1 - cov) + 0xE5 * cov;
            cb = cb * (1 - cov) + 0xE1 * cov;
          }
          final core = (0.5 - sdCircle(px, py, 54, 17, 3.2) / scale).clamp(0.0, 1.0);
          cr = cr * (1 - core) + 0xE8 * core;
          cg = cg * (1 - core) + 0xA8 * core;
          cb = cb * (1 - core) + 0x38 * core;
          if (round) {
            final d = sdCircle(px, py, 54, 54, 54);
            final cov = (0.5 - d / scale).clamp(0.0, 1.0);
            cr = 255 * (1 - cov) + cr * cov;
            cg = 255 * (1 - cov) + cg * cov;
            cb = 255 * (1 - cov) + cb * cov;
          }
          r += cr;
          g += cg;
          b += cb;
        }
      }
      final n = (ss * ss).toDouble();
      final o = (y * size + x) * 3;
      out[o] = (r / n).round().clamp(0, 255);
      out[o + 1] = (g / n).round().clamp(0, 255);
      out[o + 2] = (b / n).round().clamp(0, 255);
    }
  }
  return out;
}

// ---------------------------------------------------------------- minimal PNG writer
final List<int> crcTable = () {
  final t = List<int>.filled(256, 0);
  for (var n = 0; n < 256; n++) {
    var c = n;
    for (var k = 0; k < 8; k++) {
      c = (c & 1) != 0 ? (0xEDB88320 ^ (c >> 1)) : (c >> 1);
    }
    t[n] = c;
  }
  return t;
}();

int crc32(List<int> bytes) {
  var c = 0xFFFFFFFF;
  for (final b in bytes) {
    c = crcTable[(c ^ b) & 0xFF] ^ (c >> 8);
  }
  return c ^ 0xFFFFFFFF;
}

List<int> be32(int v) => [(v >> 24) & 0xFF, (v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF];

void addChunk(BytesBuilder out, String type, List<int> data) {
  final typeBytes = type.codeUnits;
  out.add(be32(data.length));
  out.add(typeBytes);
  out.add(data);
  out.add(be32(crc32([...typeBytes, ...data])));
}

Uint8List encodePng(int size, Uint8List rgb) {
  final raw = BytesBuilder();
  for (var y = 0; y < size; y++) {
    raw.addByte(0); // filter: none
    raw.add(rgb.sublist(y * size * 3, (y + 1) * size * 3));
  }
  final out = BytesBuilder();
  out.add([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]);
  addChunk(out, 'IHDR', [...be32(size), ...be32(size), 8, 2, 0, 0, 0]);
  addChunk(out, 'IDAT', ZLibEncoder(level: 9).convert(raw.toBytes()));
  addChunk(out, 'IEND', const []);
  return out.toBytes();
}

void main(List<String> args) {
  final dir = Directory(args.isNotEmpty ? args[0] : 'store')..createSync(recursive: true);
  for (final size in [512, 192]) {
    File('${dir.path}/icon-$size.png').writeAsBytesSync(encodePng(size, render(size, round: false)));
  }
  File('${dir.path}/icon-round-192.png').writeAsBytesSync(encodePng(192, render(192, round: true)));
  stdout.writeln('✔ icons written to ${dir.path}');
}
