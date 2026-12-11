import 'dart:convert';
import 'dart:io';

import 'package:archive/archive.dart';
import 'package:crypto/crypto.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:moe_memos/data/backup.dart';
import 'package:moe_memos/data/memo.dart';
import 'package:moe_memos/data/notebook.dart';

class _BackupNotebook extends ChangeNotifier implements Notebook {
  _BackupNotebook(this.directory);
  @override
  final Directory directory;
  @override
  String get scope => Notebook.local;
  @override
  List<Memo> memos = [];
  @override
  File file(String path) => File.fromUri(directory.uri.resolve(path));
  @override
  Future<Uint8List> download(Attachment attachment) =>
      file(attachment.path!).readAsBytes();
  @override
  Future<int> restore(List<Memo> restored) async {
    memos.addAll(restored);
    return restored.length;
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

void main() {
  test(
    'original Android manifest imports and exports with Markdown and bytes intact',
    () async {
      final temp = await Directory.systemTemp.createTemp('moe-backup-');
      addTearDown(() => temp.delete(recursive: true));
      const when = '2026-08-09T12:13:14Z';
      const note = '## 早晨\n\n- [x] 带钥匙 #日常';
      const payload = [1, 2, 3, 4];
      final manifest = utf8.encode(
        jsonEncode({
          'format': 'moe-memos-local',
          'version': 1,
          'exportedAt': when,
          'memos': [
            {
              'id': 'original-memo',
              'contentFile': 'memos/original.md',
              'createdAt': when,
              'updatedAt': when,
              'visibility': 'PRIVATE',
              'pinned': true,
              'archived': true,
            },
          ],
          'attachments': [
            {
              'id': 'original-file',
              'memoId': 'original-memo',
              'filename': 'report.bin',
              'createdAt': when,
              'mimeType': null,
              'file': 'resources/report.bin',
              'size': payload.length,
              'sha256': sha256.convert(payload).toString(),
            },
          ],
        }),
      );
      final archive = Archive()
        ..addFile(ArchiveFile.bytes('manifest.json', manifest))
        ..addFile(ArchiveFile.bytes('memos/original.md', utf8.encode(note)))
        ..addFile(ArchiveFile.bytes('resources/report.bin', payload));
      final book = _BackupNotebook(temp);
      final input = await book
          .file('input.zip')
          .writeAsBytes(ZipEncoder().encodeBytes(archive));
      expect(await NotebookBackup.restore(book, input), 1);
      expect(await NotebookBackup.restore(book, input), 0);
      final restored = book.memos.single;
      expect(restored.content, note);
      expect(restored.created, DateTime.parse(when));
      expect(restored.pinned && restored.archived, isTrue);
      expect(await book.download(restored.attachments.single), payload);

      final copied = _BackupNotebook(temp);
      final output = await book
          .file('round-trip.zip')
          .writeAsBytes(await NotebookBackup.export(book));
      expect(await NotebookBackup.restore(copied, output), 1);
      expect(copied.memos.single.content, note);
      expect(
        await copied.download(copied.memos.single.attachments.single),
        payload,
      );
    },
  );
}
