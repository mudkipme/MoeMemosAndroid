import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:mime/mime.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';
import 'package:sqflite/sqflite.dart';
import 'package:uuid/uuid.dart';

import 'memo.dart';
import 'memos_api.dart';

class PickedAttachment {
  const PickedAttachment(this.name, this.path);
  final String name, path;
}

enum NotebookTab { timeline, tags, archive, explore }

class NotebookPreferences {
  const NotebookPreferences({
    this.autosave = false,
    this.searchArchived = false,
    this.syncDeletions = true,
    this.visibility,
  });
  final bool autosave, searchArchived, syncDeletions;
  final String? visibility;
}

class Notebook extends ChangeNotifier {
  Notebook._(this._db, this.directory);

  static const local = 'local';
  static const _navigationTabsKey = 'navigationTabs';
  static const _secrets = FlutterSecureStorage(
    aOptions: AndroidOptions(encryptedSharedPreferences: true),
  );
  static const _uuid = Uuid();
  static const maxAttachmentBytes = 24 * 1024 * 1024;
  final Database _db;
  final Directory directory;
  String _scope = local;
  String get scope => _scope;
  List<NotebookTab> _navigationTabs = NotebookTab.values;
  List<NotebookTab> get navigationTabs => _navigationTabs;
  List<Memo> memos = [];
  List<Account> accounts = [];
  Account? get account =>
      accounts.where((item) => item.id == _scope).firstOrNull;
  MemosApi? _api;
  MemosApi? _syncApi;
  Future<void> _queue = Future.value();
  Future<void>? _sync;
  bool get syncing => _sync != null;
  Object? syncError;
  DateTime? lastSync;
  ServerInfo? serverInfo;
  String? certificateName;
  NotebookPreferences preferences = const NotebookPreferences();
  String get defaultVisibility {
    final value = preferences.visibility ?? serverInfo?.visibility;
    return const {'PRIVATE', 'PROTECTED', 'PUBLIC'}.contains(value)
        ? value!
        : 'PRIVATE';
  }

  int get pending => memos.where((memo) => memo.pending).length;
  Timer? _retry;
  Timer? _deferredSync;

  static Future<Notebook> open() async {
    final support = await getApplicationSupportDirectory();
    final directory = await Directory(
      p.join(support.path, 'attachments'),
    ).create(recursive: true);
    final db = await openDatabase(
      p.join(support.path, 'notebook.db'),
      version: 1,
      onCreate: (db, _) async {
        await db.execute(
          'CREATE TABLE memos (scope TEXT NOT NULL, id TEXT NOT NULL, data TEXT NOT NULL, PRIMARY KEY(scope, id))',
        );
        await db.execute(
          'CREATE TABLE accounts (id TEXT PRIMARY KEY, data TEXT NOT NULL)',
        );
        await db.execute(
          'CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)',
        );
      },
    );
    final notebook = Notebook._(db, directory);
    final settings = await db.query(
      'settings',
      where: 'key IN (?, ?)',
      whereArgs: ['scope', _navigationTabsKey],
    );
    final saved = {for (final row in settings) row['key']: row['value']};
    final names = (saved[_navigationTabsKey] as String?)?.split(',') ?? [];
    final tabs = NotebookTab.values.where((tab) => names.contains(tab.name));
    if (tabs.isNotEmpty) notebook._navigationTabs = List.unmodifiable(tabs);
    await notebook._loadAccounts();
    final wanted = saved['scope'];
    await notebook._activate(
      notebook.accounts.any((a) => a.id == wanted) ? wanted as String : local,
    );
    notebook._retry = Timer.periodic(const Duration(seconds: 45), (_) {
      if (notebook.pending > 0 || notebook.syncError != null) {
        unawaited(notebook.sync());
      }
    });
    unawaited(notebook.sync());
    return notebook;
  }

  Future<T> _serial<T>(Future<T> Function() action) {
    final result = _queue.then((_) => action());
    _queue = result.then<void>((_) {}, onError: (Object _, StackTrace _) {});
    return result;
  }

  Future<void> _loadAccounts() async {
    accounts = (await _db.query('accounts', orderBy: 'rowid'))
        .map(
          (row) => Account.fromJson(jsonDecode(row['data'] as String) as Json),
        )
        .toList();
  }

  Future<void> _reload() async {
    final rows = await _db.query(
      'memos',
      columns: ['data'],
      where: 'scope = ?',
      whereArgs: [_scope],
    );
    memos = rows
        .map((row) => Memo.fromJson(jsonDecode(row['data'] as String) as Json))
        .toList();
    notifyListeners();
  }

  Future<void> _activate(String scope) async {
    final account = accounts.where((item) => item.id == scope).firstOrNull;
    final token = account == null ? null : await _secrets.read(key: account.id);
    final certificate = account == null
        ? null
        : await _readCertificate(account.id);
    final rows = await _db.query(
      'settings',
      where: 'key = ?',
      whereArgs: ['preferences:$scope'],
    );
    final saved = rows.isEmpty
        ? <String, dynamic>{}
        : jsonDecode(rows.single['value'] as String) as Json;
    final api = account != null && token != null
        ? MemosApi(account, token, tls: certificate?.securityContext())
        : null;
    await _db.insert('settings', {
      'key': 'scope',
      'value': scope,
    }, conflictAlgorithm: ConflictAlgorithm.replace);
    if (_api != _syncApi) _api?.close();
    _scope = scope;
    _api = api;
    _deferredSync?.cancel();
    preferences = NotebookPreferences(
      autosave: saved['autosave'] == true,
      searchArchived: saved['searchArchived'] == true,
      syncDeletions: saved['syncDeletions'] != false,
      visibility: saved['visibility'] as String?,
    );
    certificateName = certificate?.name;
    serverInfo = null;
    syncError = account != null && token == null
        ? const MemosException(401)
        : null;
    lastSync = null;
    await _reload();
    if (api != null) unawaited(_readServerInfo(api));
  }

  Future<ClientCertificate?> _readCertificate(String id) async {
    final raw = await _secrets.read(key: 'certificate:$id');
    return raw == null
        ? null
        : ClientCertificate.fromJson(jsonDecode(raw) as Json);
  }

  Future<void> _readServerInfo(MemosApi api) async {
    try {
      final info = await api.info();
      if (api != _api) return;
      serverInfo = info;
      notifyListeners();
    } catch (_) {
      // Optional server metadata does not affect notebook access.
    }
  }

  Future<void> setPreferences({
    bool? autosave,
    bool? searchArchived,
    bool? syncDeletions,
    String? visibility,
  }) => _serial(() async {
    final value = NotebookPreferences(
      autosave: autosave ?? preferences.autosave,
      searchArchived: searchArchived ?? preferences.searchArchived,
      syncDeletions: syncDeletions ?? preferences.syncDeletions,
      visibility: visibility == 'SERVER'
          ? null
          : visibility ?? preferences.visibility,
    );
    await _db.insert('settings', {
      'key': 'preferences:$_scope',
      'value': jsonEncode({
        'autosave': value.autosave,
        'searchArchived': value.searchArchived,
        'syncDeletions': value.syncDeletions,
        'visibility': value.visibility,
      }),
    }, conflictAlgorithm: ConflictAlgorithm.replace);
    preferences = value;
    notifyListeners();
  });

  Future<void> setNavigationTabs(Iterable<NotebookTab> tabs) =>
      _serial(() async {
        final selection = NotebookTab.values.where(tabs.contains).toList();
        if (selection.isEmpty) {
          throw ArgumentError('At least one tab must remain visible');
        }
        await _db.insert('settings', {
          'key': _navigationTabsKey,
          'value': selection.map((tab) => tab.name).join(','),
        }, conflictAlgorithm: ConflictAlgorithm.replace);
        _navigationTabs = List.unmodifiable(selection);
        notifyListeners();
      });

  Future<void> switchTo(String scope) async {
    await _serial(() => _activate(scope));
    unawaited(sync());
  }

  Future<void> connect(
    String url,
    String token, {
    String? label,
    ClientCertificate? certificate,
    Account? existing,
    bool removeCertificate = false,
  }) async {
    final accessToken = token.isEmpty && existing != null
        ? await _secrets.read(key: existing.id) ?? ''
        : token;
    if (accessToken.isEmpty) throw const MemosException(401);
    final identity = removeCertificate
        ? null
        : certificate ??
              (existing == null ? null : await _readCertificate(existing.id));
    if (identity != null && MemosApi.serverUri(url).scheme != 'https') {
      throw const FormatException('certificate-https');
    }
    final verified = await MemosApi.authenticate(
      url,
      accessToken,
      tls: identity?.securityContext(),
    );
    if (existing != null &&
        (verified.url != existing.url || verified.user != existing.user)) {
      throw const FormatException('account-changed');
    }
    final account = Account(
      verified.id,
      verified.url,
      verified.user,
      label == null || label.trim().isEmpty ? verified.label : label.trim(),
      verified.api,
    );
    await _serial(() async {
      await _secrets.write(key: account.id, value: accessToken);
      if (identity != null) {
        await _secrets.write(
          key: 'certificate:${account.id}',
          value: jsonEncode(identity.toJson()),
        );
      } else if (removeCertificate) {
        await _secrets.delete(key: 'certificate:${account.id}');
      }
      await _db.insert('accounts', {
        'id': account.id,
        'data': jsonEncode(account.toJson()),
      }, conflictAlgorithm: ConflictAlgorithm.replace);
      await _loadAccounts();
      await _activate(account.id);
    });
    unawaited(sync());
  }

  Future<void> disconnect() async {
    await _serial(() async {
      final account = this.account;
      if (account == null) return;
      await _secrets.delete(key: account.id);
      await _secrets.delete(key: 'certificate:${account.id}');
      await _db.delete('accounts', where: 'id = ?', whereArgs: [account.id]);
      await _loadAccounts();
      await _activate(local);
    });
  }

  Future<void> _write(DatabaseExecutor db, Memo memo, {String? scope}) async {
    await db.insert('memos', {
      'scope': scope ?? _scope,
      'id': memo.id,
      'data': jsonEncode(memo.toJson()),
    }, conflictAlgorithm: ConflictAlgorithm.replace);
  }

  Future<void> _remove(DatabaseExecutor db, String id, {String? scope}) async {
    await db.delete(
      'memos',
      where: 'scope = ? AND id = ?',
      whereArgs: [scope ?? _scope, id],
    );
  }

  File file(String path) => File(p.join(directory.path, path));

  Future<Memo> save(
    Memo? original,
    String content,
    String visibility,
    List<Attachment> retained,
    List<PickedAttachment> added, {
    bool syncNow = true,
  }) async {
    final scope = _scope;
    final saved = await _serial(() async {
      if (scope != _scope) throw StateError('Notebook changed');
      final imported = <Attachment>[];
      late final Memo memo;
      try {
        for (final item in added) {
          final source = File(item.path);
          if (await source.length() > maxAttachmentBytes) {
            throw const FormatException('attachment-size');
          }
          final id = _uuid.v4();
          await source.copy(file(id).path);
          imported.add(
            Attachment(
              id: id,
              name: item.name,
              type: lookupMimeType(item.name) ?? 'application/octet-stream',
              path: id,
            ),
          );
        }
        final now = DateTime.now().toUtc();
        final current = original == null
            ? null
            : memos.where((memo) => memo.id == original.id).firstOrNull;
        if (original != null && (current == null || current.deleted)) {
          throw StateError('Memo removed');
        }
        final removed =
            original?.attachments
                .map((item) => item.id)
                .toSet()
                .difference(retained.map((item) => item.id).toSet()) ??
            <String>{};
        final files =
            current?.attachments.where((item) => !removed.contains(item.id)) ??
            retained;
        final changes = {
          ...?current?.changes,
          if (original == null || content != original.content)
            MemoField.content,
          if (original == null || visibility != original.visibility)
            MemoField.visibility,
          if (removed.isNotEmpty || imported.isNotEmpty) MemoField.attachments,
        };
        memo =
            (current ??
                    original ??
                    Memo(
                      id: _uuid.v4(),
                      content: '',
                      created: now,
                      updated: now,
                    ))
                .copyWith(
                  content: content != original?.content ? content : null,
                  visibility: visibility != original?.visibility
                      ? visibility
                      : null,
                  updated: now,
                  attachments: [...files, ...imported],
                  pending: _scope != local && changes.isNotEmpty,
                  changes: _scope == local ? {} : changes,
                );
        await _write(_db, memo);
      } catch (_) {
        for (final item in imported) {
          await file(item.path!).delete();
        }
        rethrow;
      }
      await _reload();
      return memo;
    });
    _deferredSync?.cancel();
    if (syncNow) {
      unawaited(sync());
    } else if (_api != null && _scope == scope) {
      _deferredSync = Timer(
        const Duration(seconds: 4),
        () => unawaited(sync()),
      );
    }
    return saved;
  }

  Future<void> change(
    String id, {
    bool? pinned,
    bool? archived,
    bool delete = false,
    bool? deleteFromServer,
    String? content,
  }) async {
    final scope = _scope;
    await _serial(() async {
      if (scope != _scope) return;
      final memo = memos
          .where((item) => item.id == id && !item.deleted)
          .firstOrNull;
      if (memo == null) return;
      if (delete && _scope == local) {
        await _remove(_db, id);
      } else if (delete) {
        await _write(
          _db,
          memo.markDeleted(
            onServer: deleteFromServer ?? preferences.syncDeletions,
            at: DateTime.now().toUtc(),
          ),
        );
      } else {
        await _write(
          _db,
          memo.copyWith(
            pinned: pinned,
            archived: archived,
            content: content,
            updated: DateTime.now().toUtc(),
            pending: _scope != local,
            changes: {
              ...memo.changes,
              if (pinned != null) MemoField.pinned,
              if (archived != null) MemoField.state,
              if (content != null) MemoField.content,
            },
          ),
        );
      }
      await _reload();
    });
    unawaited(sync());
  }

  Future<void> sync() {
    final api = _api;
    if (api == null) return Future.value();
    if (_sync != null) return _sync!;
    _syncApi = api;
    syncError = null;
    _sync = _syncAccount(api).whenComplete(() {
      _sync = null;
      _syncApi = null;
      if (api != _api) api.close();
      notifyListeners();
      if (api != _api || (syncError == null && pending > 0)) unawaited(sync());
    });
    notifyListeners();
    return _sync!;
  }

  Future<void> _record(
    String scope,
    Memo sent, {
    required bool complete,
  }) => _serial(() async {
    final rows = await _db.query(
      'memos',
      columns: ['data'],
      where: 'scope = ? AND id = ?',
      whereArgs: [scope, sent.id],
    );
    if (rows.isEmpty) return;
    final current = Memo.fromJson(
      jsonDecode(rows.single['data'] as String) as Json,
    );
    if (!current.deleted && current.updated.isAtSameMomentAs(sent.updated)) {
      await _write(
        _db,
        sent.copyWith(pending: !complete, changes: complete ? {} : null),
        scope: scope,
      );
    } else {
      // Preserve edits made during the request and carry over acknowledged server IDs.
      final uploads = {
        for (final file in sent.attachments)
          if (file.remote != null) file.id: file,
      };
      await _write(
        _db,
        current.copyWith(
          remoteId: sent.remoteId,
          attachments: current.attachments
              .map((file) => uploads[file.id] ?? file)
              .toList(),
        ),
        scope: scope,
      );
    }
    if (_scope == scope) await _reload();
  });

  Future<void> _syncAccount(MemosApi api) async {
    final scope = api.account.id;
    final pendingIds = memos
        .where((memo) => memo.pending)
        .map((memo) => memo.id)
        .toList();
    try {
      pushLoop:
      for (final id in pendingIds) {
        if (api != _api) return;
        final current = memos
            .where((memo) => memo.id == id && memo.pending)
            .firstOrNull;
        if (current == null) continue;
        var memo = current;
        if (memo.deleted) {
          if (memo.remoteId != null) await api.delete(memo.remoteId!);
          await _serial(() async {
            await _remove(_db, id, scope: scope);
            if (_scope == scope) await _reload();
          });
          continue;
        }
        final files = [...memo.attachments];
        for (var i = 0; i < files.length; i++) {
          if (files[i].remote != null) continue;
          files[i] = await api.upload(files[i], directory);
          memo = memo.copyWith(attachments: [...files]);
          await _record(scope, memo, complete: false);
          if (api != _api) return;
          if (_isDeleted(id)) continue pushLoop;
        }
        if (api != _api) return;
        if (memo.remoteId == null) {
          final remoteId = await api.create(memo);
          memo = memo.copyWith(remoteId: remoteId);
          await _record(scope, memo, complete: false);
          if (api != _api) return;
          if (_isDeleted(id)) continue;
          await api.update(
            memo,
            fields: {
              if (memo.archived) MemoField.state,
              if (memo.pinned) MemoField.pinned,
            },
          );
        } else {
          await api.update(memo);
        }
        await _record(scope, memo, complete: true);
      }
      if (api != _api) return;
      final active = await api.list();
      final archived = await api.list(archived: true);
      final received = {
        for (final memo in [...archived, ...active]) memo.remoteId!: memo,
      };
      await _serial(() async {
        if (api != _api) return;
        final oldByRemote = {
          for (final memo in memos)
            if (memo.remoteId != null) memo.remoteId!: memo,
        };
        await _db.transaction((tx) async {
          for (final entry in received.entries) {
            final old = oldByRemote[entry.key];
            if (old?.keepOnPull == true) continue;
            final files = entry.value.attachments.map((incoming) {
              final cached = old?.attachments
                  .where(
                    (a) =>
                        a.remote?.toString() == incoming.remote?.toString() &&
                        a.path != null,
                  )
                  .firstOrNull;
              return cached ?? incoming;
            }).toList();
            await _write(
              tx,
              entry.value.copyWith(id: old?.id, attachments: files),
            );
          }
          for (final old in oldByRemote.values.where(
            (memo) => !memo.keepOnPull && !received.containsKey(memo.remoteId),
          )) {
            await _remove(tx, old.id);
          }
        });
        lastSync = DateTime.now();
        await _reload();
      });
    } catch (error) {
      if (api == _api) syncError = error;
    }
  }

  bool _isDeleted(String id) =>
      memos.any((memo) => memo.id == id && memo.deleted);

  Future<MemoPage> explore([String? cursor]) async {
    final api = _api;
    if (api == null) throw const MemosException(401);
    final page = await api.explore(cursor);
    if (api != _api) return (memos: const <Memo>[], next: null);
    final deletedIds = {
      for (final memo in memos)
        if (memo.deleted && memo.remoteId != null) memo.remoteId!,
    };
    return (
      memos: page.memos
          .where((memo) => !deletedIds.contains(memo.remoteId))
          .toList(),
      next: page.next,
    );
  }

  Future<Uint8List> download(Attachment attachment) async {
    if (attachment.path != null) return file(attachment.path!).readAsBytes();
    final api = _api;
    if (api == null || attachment.url == null) throw const FormatException();
    return api.download(attachment.url!);
  }

  Future<int> restore(List<Memo> restored) => _serial(() async {
    if (_scope != local) throw StateError('Local notebook required');
    final existing = memos.map((memo) => memo.id).toSet();
    final fresh = restored.where((memo) => existing.add(memo.id)).toList();
    await _db.transaction((tx) async {
      for (final memo in fresh) {
        await _write(tx, memo);
      }
    });
    await _reload();
    return fresh.length;
  });

  @override
  void dispose() {
    _retry?.cancel();
    _deferredSync?.cancel();
    unawaited(
      _queue.then((_) async {
        _api?.close();
        await _db.close();
      }),
    );
    super.dispose();
  }
}
