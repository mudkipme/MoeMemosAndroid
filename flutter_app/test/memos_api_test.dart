import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:moe_memos/data/memo.dart';
import 'package:moe_memos/data/memos_api.dart';

http.Response jsonResponse(Object data) => http.Response.bytes(
  utf8.encode(jsonEncode(data)),
  200,
  headers: {'content-type': 'application/json; charset=utf-8'},
);

void main() {
  const host = 'https://notes.example.net/notes/';
  test('detects the three REST routes through a server subdirectory', () async {
    for (final (version, route, response) in [
      (
        ApiVersion.calendar,
        '/notes/api/auth/me',
        {
          'user': {'name': 'users/alex'},
        },
      ),
      (
        ApiVersion.versioned,
        '/notes/api/v1/auth/me',
        {
          'user': {'name': 'users/alex'},
        },
      ),
      (
        ApiVersion.legacy,
        '/notes/api/v1/user/me',
        {'id': 3, 'nickname': 'Alex'},
      ),
    ]) {
      final client = MockClient((request) async {
        expect(request.headers['Authorization'], 'Bearer secret');
        if (request.url.path == route) return jsonResponse(response);
        return http.Response('', 404);
      });
      final account = await MemosApi.authenticate(
        host,
        'secret',
        client: client,
      );
      expect(account.api, version);
      expect(account.url, host);
      client.close();
    }
  });

  test('loads the complete personal feed and excludes replies', () async {
    final client = MockClient((request) async {
      expect(request.url.path, '/notes/api/memos');
      expect(request.url.queryParameters['state'], 'ARCHIVED');
      expect(request.url.queryParameters['filter'], 'creator == "users/alex"');
      return request.url.queryParameters['pageToken'] == 'next'
          ? jsonResponse({
              'memos': [
                {'name': 'memos/two', 'state': 'ARCHIVED', 'content': '归档 #工作'},
              ],
            })
          : jsonResponse({
              'memos': [
                {'name': 'memos/one'},
                {'name': 'memos/reply', 'parent': 'memos/one'},
              ],
              'nextPageToken': 'next',
            });
    });
    final api = MemosApi(
      const Account('a', host, 'users/alex', 'Alex', ApiVersion.calendar),
      'secret',
      client: client,
    );
    final memos = await api.list(archived: true);
    expect(memos.map((memo) => memo.remoteId), ['memos/one', 'memos/two']);
    expect(memos.last.tags, {'工作'});
    api.close();
  });

  test(
    'uses the versioned update mask and removes attachments explicitly',
    () async {
      final client = MockClient((request) async {
        expect(request.method, 'PATCH');
        expect(request.url.path, '/notes/api/v1/memos/note');
        expect(
          request.url.queryParameters['updateMask'],
          'content,visibility,attachments,pinned,state',
        );
        expect(jsonDecode(request.body), {
          'content': 'Updated',
          'visibility': 'PRIVATE',
          'attachments': [],
          'pinned': true,
          'state': 'ARCHIVED',
        });
        return jsonResponse({'name': 'memos/note'});
      });
      final api = MemosApi(
        const Account('a', host, 'users/alex', 'Alex', ApiVersion.versioned),
        'secret',
        client: client,
      );
      await api.update(
        Memo(
          id: 'local',
          content: 'Updated',
          created: DateTime.utc(2026),
          updated: DateTime.utc(2026),
          remoteId: 'memos/note',
          archived: true,
          pinned: true,
        ),
      );
      api.close();
    },
  );

  test(
    'keeps access token scoped to the configured Memos installation',
    () async {
      final client = MockClient((request) async {
        final owns =
            request.url.host == 'notes.example.net' &&
            request.url.path.startsWith('/notes/');
        expect(request.headers['Authorization'], owns ? 'Bearer secret' : null);
        return http.Response('file', 200);
      });
      final api = MemosApi(
        const Account('a', host, 'users/alex', 'Alex', ApiVersion.calendar),
        'secret',
        client: client,
      );
      await api.download('${host}file/attachments/image');
      await api.download('https://notes.example.net/another-app/file');
      await api.download('https://files.example.net/file');
      api.close();
    },
  );
  test(
    'paginates discovery using the server cursor and omits replies',
    () async {
      final api = MemosApi(
        const Account('a', host, 'users/alex', 'Alex', ApiVersion.calendar),
        'token',
        client: MockClient((request) async {
          expect(request.url.path, '/notes/api/memos');
          expect(
            request.url.queryParameters['filter'],
            'visibility in ["PUBLIC", "PROTECTED"]',
          );
          return request.url.queryParameters['pageToken'] == 'opaque+cursor'
              ? jsonResponse({
                  'memos': [
                    {'name': 'memos/two'},
                  ],
                })
              : jsonResponse({
                  'memos': [
                    {'name': 'memos/one'},
                    {'name': 'memos/reply', 'parent': 'memos/one'},
                  ],
                  'nextPageToken': 'opaque+cursor',
                });
        }),
      );
      addTearDown(api.close);
      final first = await api.explore();
      expect(first.memos.single.remoteId, 'memos/one');
      final second = await api.explore(first.next);
      expect(second.memos.single.remoteId, 'memos/two');
      expect(second.next, isNull);
    },
  );

  test('reads the server version and default visibility', () async {
    final api = MemosApi(
      const Account('a', host, 'users/alex', 'Alex', ApiVersion.versioned),
      'token',
      client: MockClient(
        (request) async => switch (request.url.path) {
          '/notes/api/v1/instance/profile' => jsonResponse({
            'version': '0.31.0',
          }),
          '/notes/api/v1/users/alex/settings/GENERAL' => jsonResponse({
            'generalSetting': {'memoVisibility': 'PROTECTED'},
          }),
          _ => http.Response('', 404),
        },
      ),
    );
    addTearDown(api.close);
    expect(await api.info(), (version: '0.31.0', visibility: 'PROTECTED'));
  });
}
