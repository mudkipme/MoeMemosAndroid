import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:http/http.dart' as http;
import 'package:http/io_client.dart';
import 'package:path/path.dart' as p;

import 'memo.dart';

class MemosException implements Exception {
  const MemosException(this.status);
  final int status;
}

class ClientCertificate {
  const ClientCertificate(this.name, this.bytes, this.password);
  final String name, password;
  final List<int> bytes;

  factory ClientCertificate.fromJson(Json json) => ClientCertificate(
    json['name'] as String,
    base64Decode(json['data'] as String),
    json['password'] as String,
  );

  Json toJson() => {
    'name': name,
    'data': base64Encode(bytes),
    'password': password,
  };

  SecurityContext securityContext() {
    final context = SecurityContext(withTrustedRoots: true);
    if (!Platform.isIOS) {
      context.useCertificateChainBytes(bytes, password: password);
    }
    context.usePrivateKeyBytes(bytes, password: password);
    return context;
  }
}

typedef MemoPage = ({List<Memo> memos, String? next});
typedef ServerInfo = ({String? version, String? visibility});

class MemosApi {
  MemosApi(
    this.account,
    this.token, {
    http.Client? client,
    SecurityContext? tls,
  }) : _client =
           client ??
           (tls == null ? http.Client() : IOClient(HttpClient(context: tls))),
       _externalClient = tls == null ? null : http.Client();

  final Account account;
  final String token;
  final http.Client _client;
  final http.Client? _externalClient;
  bool get legacy => account.api == ApiVersion.legacy;
  String get _prefix => account.api == ApiVersion.calendar ? 'api/' : 'api/v1/';
  String get _memos => legacy ? 'memo' : 'memos';
  Uri get base => Uri.parse(account.url);

  static Uri serverUri(String text) {
    final uri = Uri.tryParse(text.trim());
    if (uri == null ||
        !{'https', 'http'}.contains(uri.scheme) ||
        uri.host.isEmpty ||
        uri.hasQuery ||
        uri.hasFragment ||
        uri.userInfo.isNotEmpty) {
      throw const FormatException();
    }
    return uri.replace(path: '${uri.path.replaceFirst(RegExp(r'/+$'), '')}/');
  }

  static Future<Account> authenticate(
    String url,
    String token, {
    http.Client? client,
    SecurityContext? tls,
  }) async {
    final base = serverUri(url).toString();
    // Authenticate against the gateway appropriate for the server generation.
    for (final version in ApiVersion.values.reversed) {
      final api = MemosApi(
        Account('', base, '', '', version),
        token,
        client: client,
        tls: tls,
      );
      try {
        final response = await api._request(
          'GET',
          api.legacy ? 'user/me' : 'auth/me',
        );
        final json = api.legacy
            ? response as Json
            : (response as Json)['user'] as Json?;
        final user = json?[api.legacy ? 'id' : 'name']?.toString();
        if (user == null || user.isEmpty) throw const MemosException(401);
        final label =
            (json?['displayName'] ??
                    json?['nickname'] ??
                    json?['username'] ??
                    user)
                .toString();
        return Account(
          jsonEncode([base, user]),
          base,
          user,
          label.isEmpty ? user : label,
          version,
        );
      } on MemosException catch (error) {
        if (!{404, 405, 410}.contains(error.status)) rethrow;
      } on FormatException {
        // Some servers respond with their HTML frontend on an unknown path.
      } finally {
        if (client == null) api.close();
      }
    }
    throw const MemosException(404);
  }

  void close() {
    _client.close();
    _externalClient?.close();
  }

  Future<http.Response> _send(
    http.BaseRequest request, {
    bool authorize = true,
  }) async {
    request.followRedirects = false;
    if (authorize) request.headers['Authorization'] = 'Bearer $token';
    final client = authorize ? _client : _externalClient ?? _client;
    final response = await client
        .send(request)
        .then(http.Response.fromStream)
        .timeout(const Duration(seconds: 25));
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw MemosException(response.statusCode);
    }
    return response;
  }

  Future<dynamic> _request(
    String method,
    String route, {
    Json? body,
    Map<String, String>? query,
  }) async {
    final request = http.Request(
      method,
      base.resolve('$_prefix$route').replace(queryParameters: query),
    );
    request.headers['Accept'] = 'application/json';
    if (body != null) {
      request.headers['Content-Type'] = 'application/json; charset=utf-8';
      request.body = jsonEncode(body);
    }
    final response = await _send(request);
    return response.bodyBytes.isEmpty
        ? null
        : jsonDecode(utf8.decode(response.bodyBytes));
  }

  String _memoPath(String id) =>
      '$_memos/${Uri.encodeComponent(id.split('/').last)}';

  DateTime _date(dynamic value) {
    if (value is num) {
      return DateTime.fromMillisecondsSinceEpoch(
        value.toInt() * 1000,
        isUtc: true,
      );
    }
    return DateTime.tryParse(value?.toString() ?? '') ?? DateTime.utc(1970);
  }

  Attachment _attachment(Json json, {Attachment? local}) {
    final remoteId = json[legacy ? 'id' : 'name'].toString();
    final name = json['filename'] as String? ?? local?.name ?? 'Attachment';
    final key = json['uid'] ?? json['name'];
    final route = legacy
        ? [
            'o',
            'r',
            if (key != null && key != '')
              key.toString()
            else ...[
              remoteId,
              (json['publicId'] ?? name).toString(),
            ],
          ]
        : ['file', ...remoteId.split('/'), name];
    return Attachment(
      id: local?.id ?? remoteId,
      name: name,
      type:
          json['type'] as String? ?? local?.type ?? 'application/octet-stream',
      path: local?.path,
      url: (json['externalLink'] as String?)?.isNotEmpty == true
          ? base.resolve(json['externalLink'] as String).toString()
          : base.resolve(route.map(Uri.encodeComponent).join('/')).toString(),
      remote: legacy ? {'id': json['id']} : {'name': remoteId},
    );
  }

  Memo _memo(Json json) {
    final id = json[legacy ? 'id' : 'name'].toString();
    return Memo(
      id: 'remote:$id',
      remoteId: id,
      content: json['content'] as String? ?? '',
      created: _date(json[legacy ? 'createdTs' : 'createTime']),
      updated: _date(json[legacy ? 'updatedTs' : 'updateTime']),
      pinned: json['pinned'] == true,
      archived: json[legacy ? 'rowStatus' : 'state'] == 'ARCHIVED',
      visibility: json['visibility'] as String? ?? 'PRIVATE',
      attachments:
          (json[legacy ? 'resourceList' : 'attachments'] as List? ?? [])
              .cast<Json>()
              .map(_attachment)
              .toList(),
      serverTags: (json['tags'] as List? ?? []).cast<String>(),
      author: (json['creatorName'] ?? json['creator'])
          ?.toString()
          .split('/')
          .last,
      location: json['location'] as Json?,
    );
  }

  Future<List<Memo>> list({bool archived = false}) async {
    if (legacy) {
      final response = await _request(
        'GET',
        _memos,
        query: {
          'creatorId': account.user,
          'rowStatus': archived ? 'ARCHIVED' : 'NORMAL',
        },
      );
      return (response as List).cast<Json>().map(_memo).toList();
    }
    final memos = <Memo>[];
    final seen = <String>{};
    var cursor = '';
    do {
      final response =
          await _request(
                'GET',
                _memos,
                query: {
                  'pageSize': '100',
                  'state': archived ? 'ARCHIVED' : 'NORMAL',
                  'filter': 'creator == ${jsonEncode(account.user)}',
                  if (cursor.isNotEmpty) 'pageToken': cursor,
                },
              )
              as Json;
      final rows = (response['memos'] as List? ?? []).cast<Json>();
      memos.addAll(
        rows
            .where((row) => (row['parent'] as String? ?? '').isEmpty)
            .map(_memo),
      );
      cursor = response['nextPageToken'] as String? ?? '';
      if (cursor.isNotEmpty && !seen.add(cursor)) throw const FormatException();
    } while (cursor.isNotEmpty);
    return memos;
  }

  Future<MemoPage> explore([String? cursor]) async {
    const size = 20;
    if (legacy) {
      final offset = int.parse(cursor ?? '0');
      final rows =
          (await _request(
                    'GET',
                    'memo/all',
                    query: {'limit': '$size', 'offset': '$offset'},
                  )
                  as List)
              .cast<Json>();
      return (
        memos: rows
            .where((row) => ['PUBLIC', 'PROTECTED'].contains(row['visibility']))
            .map(_memo)
            .toList(),
        next: rows.length < size ? null : '${offset + rows.length}',
      );
    }
    final response =
        await _request(
              'GET',
              _memos,
              query: {
                'pageSize': '$size',
                'filter': 'visibility in ["PUBLIC", "PROTECTED"]',
                'pageToken': ?cursor,
              },
            )
            as Json;
    final next = response['nextPageToken'] as String?;
    final rows = (response['memos'] as List? ?? []).cast<Json>();
    return (
      memos: rows
          .where((row) => (row['parent'] as String? ?? '').isEmpty)
          .map(_memo)
          .toList(),
      next: next == null || next.isEmpty || next == cursor ? null : next,
    );
  }

  Future<ServerInfo> info() async {
    Future<Json?> read(String route) async {
      try {
        return await _request('GET', route) as Json?;
      } on Exception {
        return null;
      }
    }

    final results = await Future.wait([
      read(legacy ? 'status' : 'instance/profile'),
      read(legacy ? 'user/me' : '${account.user}/settings/GENERAL'),
    ]);
    final profile = legacy ? (results[0]?['profile']) : results[0];
    final user = results[1];
    String? visibility;
    if (legacy && user?['userSettingList'] is List) {
      for (final setting in user!['userSettingList'] as List) {
        if (setting is Json && setting['key'] == 'memo-visibility') {
          visibility = setting['value']?.toString().replaceAll('"', '');
        }
      }
    }
    final general = user?['generalSetting'];
    if (general is Json) visibility = general['memoVisibility'] as String?;
    return (
      version: profile is Json ? profile['version'] as String? : null,
      visibility: visibility,
    );
  }

  Future<Attachment> upload(Attachment attachment, Directory directory) async {
    final file = File(p.join(directory.path, attachment.path!));
    final dynamic result;
    if (legacy) {
      final request = http.MultipartRequest(
        'POST',
        base.resolve('${_prefix}resource/blob'),
      );
      request.files.add(
        await http.MultipartFile.fromPath(
          'file',
          file.path,
          filename: attachment.name,
        ),
      );
      final response = await _send(request);
      result = jsonDecode(utf8.decode(response.bodyBytes));
    } else {
      result = await _request(
        'POST',
        'attachments',
        body: {
          'filename': attachment.name,
          'type': attachment.type,
          'content': base64Encode(await file.readAsBytes()),
        },
      );
    }
    return _attachment(result as Json, local: attachment);
  }

  Json _content(Memo memo, Set<MemoField> fields) => {
    if (fields.contains(MemoField.content)) 'content': memo.content,
    if (fields.contains(MemoField.visibility)) 'visibility': memo.visibility,
    if (fields.contains(MemoField.attachments))
      if (legacy)
        'resourceIdList': memo.attachments
            .map((file) => file.remote!['id'])
            .toList()
      else
        'attachments': memo.attachments.map((file) => file.remote!).toList(),
  };

  Future<String> create(Memo memo) async {
    final json =
        await _request(
              'POST',
              _memos,
              body: {
                ..._content(memo, MemoField.values.toSet()),
                if (legacy)
                  'createdTs': memo.created.millisecondsSinceEpoch ~/ 1000
                else
                  'createTime': memo.created.toUtc().toIso8601String(),
                if (!legacy && memo.location != null) 'location': memo.location,
              },
            )
            as Json;
    final id = json[legacy ? 'id' : 'name']?.toString();
    if (id == null || id.isEmpty) throw const FormatException();
    return id;
  }

  Future<void> update(Memo memo, {Set<MemoField>? fields}) async {
    final id = memo.remoteId!;
    final changed =
        fields ??
        (memo.changes.isEmpty ? MemoField.values.toSet() : memo.changes);
    final body = _content(memo, changed);
    if (changed.contains(MemoField.state)) {
      body[legacy ? 'rowStatus' : 'state'] = memo.archived
          ? 'ARCHIVED'
          : 'NORMAL';
    }
    if (legacy) {
      if (body.isNotEmpty) {
        await _request(
          'PATCH',
          _memoPath(id),
          body: {...body, 'id': int.parse(id)},
        );
      }
      if (changed.contains(MemoField.pinned)) {
        await _request(
          'POST',
          '${_memoPath(id)}/organizer',
          body: {'pinned': memo.pinned},
        );
      }
      return;
    }
    if (changed.contains(MemoField.pinned)) body['pinned'] = memo.pinned;
    if (body.isEmpty) return;
    final mask = MemoField.values
        .where(changed.contains)
        .map((field) => field.name)
        .join(',');
    await _request(
      'PATCH',
      _memoPath(id),
      body: body,
      query: {'updateMask': mask},
    );
  }

  Future<void> delete(String id) async {
    try {
      await _request('DELETE', _memoPath(id));
    } on MemosException catch (error) {
      if (error.status != 404) rethrow;
    }
  }

  Future<Uint8List> download(String url) async {
    final uri = Uri.parse(url);
    if (!{'http', 'https'}.contains(uri.scheme)) throw const FormatException();
    final response = await _send(
      http.Request('GET', uri),
      authorize: owns(uri),
    );
    return response.bodyBytes;
  }

  bool owns(Uri uri) =>
      uri.origin == base.origin && uri.path.startsWith(base.path);
}
