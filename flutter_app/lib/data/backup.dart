import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:archive/archive.dart';
import 'package:crypto/crypto.dart';
import 'package:intl/intl.dart';
import 'package:mime/mime.dart';
import 'package:uuid/uuid.dart';

import 'memo.dart';
import 'notebook.dart';

class NotebookBackup {
  static const _format = 'moe-memos-local';
  static const _maxBytes = 96 * 1024 * 1024;
  static const _uuid = Uuid();

  static Future<Uint8List> export(Notebook book) async {
    if (book.scope != Notebook.local) {
      throw StateError('Local notebook required');
    }
    final archive = Archive();
    final notes = <Json>[];
    final files = <Json>[];
    var size = 0;
    void add(String path, List<int> bytes) {
      size += bytes.length;
      if (size > _maxBytes) throw const FormatException('backup-size');
      archive.addFile(ArchiveFile(path, bytes.length, bytes));
    }

    for (final memo in book.memos.where((m) => !m.deleted)) {
      final created = memo.created.toUtc().toIso8601String();
      final contentFile = 'memos/${notes.length}.md';
      add(contentFile, utf8.encode(memo.content));
      notes.add({
        'id': memo.id,
        'contentFile': contentFile,
        'createdAt': created,
        'updatedAt': memo.updated.toUtc().toIso8601String(),
        'visibility': memo.visibility,
        'pinned': memo.pinned,
        'archived': memo.archived,
        if (memo.location != null) 'location': memo.location,
      });
      for (final item in memo.attachments) {
        final path = 'attachments/${files.length}.bin';
        final bytes = await book.download(item);
        add(path, bytes);
        files.add({
          'id': item.id,
          'memoId': memo.id,
          'filename': item.name,
          'mimeType': item.type,
          'createdAt': created,
          'file': path,
          'size': bytes.length,
          'sha256': sha256.convert(bytes).toString(),
        });
      }
    }
    add(
      'manifest.json',
      utf8.encode(
        jsonEncode({
          'format': _format,
          'version': 1,
          'exportedAt': DateTime.now().toUtc().toIso8601String(),
          'memos': notes,
          'attachments': files,
        }),
      ),
    );
    return ZipEncoder().encodeBytes(archive);
  }

  static Future<int> restore(Notebook book, File zip) async {
    if (book.scope != Notebook.local) {
      throw StateError('Local notebook required');
    }
    if (await zip.length() > _maxBytes) {
      throw const FormatException('backup-size');
    }
    final archive = ZipDecoder().decodeBytes(await zip.readAsBytes());
    final entries = <String, ArchiveFile>{};
    var size = 0;
    for (final entry in archive.files.where((item) => item.isFile)) {
      size += entry.size;
      if (size > _maxBytes) throw const FormatException('backup-size');
      if (entries.containsKey(entry.name)) throw const FormatException();
      entries[entry.name] = entry;
    }
    final manifestFile = entries['manifest.json'];
    final Json manifest;
    if (manifestFile == null) {
      manifest = _legacy(entries);
    } else {
      manifest = jsonDecode(utf8.decode(manifestFile.content)) as Json;
      if (manifest['format'] != _format || manifest['version'] != 1) {
        throw const FormatException();
      }
    }
    final attached = <String, List<Attachment>>{};
    final written = <File>[];
    try {
      final existing = book.memos.map((memo) => memo.id).toSet();
      for (final row in (manifest['attachments'] as List).cast<Json>()) {
        final id = row['memoId'] as String?;
        if (id == null || existing.contains(id)) continue;
        final name = row['filename'] as String;
        if (name.isEmpty ||
            name == '.' ||
            name == '..' ||
            RegExp(r'[/\\\x00]').hasMatch(name)) {
          throw const FormatException();
        }
        final data = entries[row['file']]?.content;
        if (data == null ||
            data.length != row['size'] ||
            sha256.convert(data).toString() != row['sha256']) {
          throw const FormatException();
        }
        final path = _uuid.v4();
        written.add(book.file(path));
        await written.last.writeAsBytes(data, flush: true);
        (attached[id] ??= []).add(
          Attachment(
            id: row['id'] as String,
            name: name,
            type:
                row['mimeType'] as String? ??
                lookupMimeType(name) ??
                'application/octet-stream',
            path: path,
          ),
        );
      }
      final restored = <Memo>[];
      for (final row in (manifest['memos'] as List).cast<Json>()) {
        final id = row['id'] as String;
        if (!existing.add(id)) continue;
        final entry = entries[row['contentFile']];
        if (entry == null) throw const FormatException();
        restored.add(
          Memo(
            id: id,
            content: utf8.decode(entry.content),
            created: DateTime.parse(row['createdAt'] as String),
            updated: DateTime.parse(row['updatedAt'] as String),
            visibility: row['visibility'] as String? ?? 'PRIVATE',
            pinned: row['pinned'] == true,
            archived: row['archived'] == true,
            location: row['location'] as Json?,
            attachments: attached.remove(id) ?? [],
          ),
        );
      }
      if (attached.isNotEmpty) throw const FormatException();
      return await book.restore(restored);
    } catch (_) {
      for (final file in written) {
        if (await file.exists()) await file.delete();
      }
      rethrow;
    }
  }

  static Json _legacy(Map<String, ArchiveFile> entries) {
    final names = <String, Json>{};
    final notes = <Json>[];
    final attachments = <Json>[];
    final memoPattern = RegExp(r'^(\d{8}-\d{6})(?:_\d+)?\.md$');
    final filePattern = RegExp(r'^(\d{8}-\d{6}(?:_\d+)?)-\d+(?:\.[^/]*)?$');
    final namespace = Namespace.url.value;
    for (final file in entries.values) {
      final match = memoPattern.firstMatch(file.name);
      if (match == null) continue;
      final timestamp = DateFormat(
        'yyyyMMdd-HHmmss',
      ).parseStrict(match[1]!).toUtc().toIso8601String();
      final row = {
        'id': _uuid.v5(
          namespace,
          'memo:${file.name}:${sha256.convert(file.content)}',
        ),
        'contentFile': file.name,
        'createdAt': timestamp,
        'updatedAt': timestamp,
      };
      names[file.name.substring(0, file.name.length - 3)] = row;
      notes.add(row);
    }
    if (notes.isEmpty) throw const FormatException();
    for (final file in entries.values) {
      final match = filePattern.firstMatch(file.name);
      final note = names[match?[1]];
      if (note == null) continue;
      final digest = sha256.convert(file.content).toString();
      attachments.add({
        'id': _uuid.v5(namespace, 'file:${note['id']}:${file.name}:$digest'),
        'memoId': note['id'],
        'filename': file.name,
        'file': file.name,
        'size': file.size,
        'sha256': digest,
      });
    }
    return {'memos': notes, 'attachments': attachments};
  }
}
