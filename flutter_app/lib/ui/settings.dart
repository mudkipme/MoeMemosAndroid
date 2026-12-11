import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../data/backup.dart';
import '../data/memos_api.dart';
import '../data/notebook.dart';
import 'style.dart';

class NotebookSettings extends StatefulWidget {
  const NotebookSettings({super.key, required this.book});
  final Notebook book;

  @override
  State<NotebookSettings> createState() => _NotebookSettingsState();
}

class _NotebookSettingsState extends State<NotebookSettings> {
  bool _busy = false;
  Notebook get book => widget.book;

  Future<void> _run(Future<void> Function() action) async {
    setState(() => _busy = true);
    try {
      await action();
    } catch (error) {
      if (mounted) {
        notice(context, switch (error) {
          FormatException(message: 'backup-size') => tr(
            context,
            '备份上限为 96 MB。',
            'Backups are limited to 96 MB.',
          ),
          _ => tr(
            context,
            '操作失败，请检查文件和存储空间后重试。',
            'Could not complete the operation. Check the file and available storage.',
          ),
        });
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _backup() => _run(() async {
    final bytes = await NotebookBackup.export(book);
    final result = await FilePicker.platform.saveFile(
      fileName:
          'moe-memos-${DateTime.now().toIso8601String().substring(0, 10)}.zip',
      bytes: bytes,
    );
    if (mounted && result != null) {
      notice(context, tr(context, '已导出备份', 'Backup exported'));
    }
  });

  Future<void> _restore() => _run(() async {
    final result = await FilePicker.platform.pickFiles(
      type: FileType.custom,
      allowedExtensions: ['zip'],
    );
    final path = result?.files.single.path;
    if (path == null) return;
    final count = await NotebookBackup.restore(book, File(path));
    if (mounted) {
      notice(context, tr(context, '已导入 $count 条笔记', 'Imported $count memos'));
    }
  });

  Future<void> _disconnect() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(tr(context, '断开这个账号？', 'Disconnect this account?')),
        content: Text(
          tr(
            context,
            '重新连接同一账号时可以继续同步待上传的笔记。',
            'Reconnect with the same account to resume syncing pending memos.',
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: Text(tr(context, '取消', 'Cancel')),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: Text(tr(context, '断开', 'Disconnect')),
          ),
        ],
      ),
    );
    if (confirmed == true && mounted) await _run(book.disconnect);
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return ListenableBuilder(
      listenable: book,
      builder: (context, _) => Scaffold(
        appBar: AppBar(title: Text(tr(context, '设置', 'Settings'))),
        body: ListView(
          padding: const EdgeInsets.fromLTRB(20, 12, 20, 28),
          children: [
            if (_busy) const LinearProgressIndicator(),
            Text(
              tr(context, '笔记本', 'Notebooks'),
              style: Theme.of(context).textTheme.titleLarge,
            ),
            const SizedBox(height: 12),
            Card(
              child: Column(
                children: [
                  ListTile(
                    leading: const Icon(Icons.phone_android_rounded),
                    title: Text(tr(context, '本地笔记本', 'On this device')),
                    trailing: book.scope == Notebook.local
                        ? Icon(Icons.check_circle, color: colors.primary)
                        : null,
                    onTap: _busy
                        ? null
                        : () => _run(() => book.switchTo(Notebook.local)),
                  ),
                  for (final item in book.accounts)
                    ListTile(
                      leading: const Icon(Icons.cloud_outlined),
                      title: Text(item.label),
                      subtitle: Text(
                        item.url,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                      trailing: book.scope == item.id
                          ? Icon(Icons.check_circle, color: colors.primary)
                          : null,
                      onTap: _busy
                          ? null
                          : () => _run(() => book.switchTo(item.id)),
                    ),
                  const Divider(height: 1),
                  ListTile(
                    leading: const Icon(Icons.add_link_rounded),
                    title: Text(
                      tr(context, '连接 Memos 服务器', 'Connect a Memos server'),
                    ),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: _busy
                        ? null
                        : () => showDialog<void>(
                            context: context,
                            builder: (_) => _ConnectDialog(book),
                          ),
                  ),
                  if (book.account != null)
                    ListTile(
                      leading: const Icon(Icons.link_off_rounded),
                      title: Text(
                        tr(context, '断开当前账号', 'Disconnect current account'),
                      ),
                      onTap: _busy ? null : _disconnect,
                    ),
                ],
              ),
            ),
            if (book.scope == Notebook.local) ...[
              const SizedBox(height: 24),
              Text(
                tr(context, '本地备份', 'Local backup'),
                style: Theme.of(context).textTheme.titleLarge,
              ),
              const SizedBox(height: 12),
              Card(
                child: Column(
                  children: [
                    ListTile(
                      leading: const Icon(Icons.upload_file_outlined),
                      title: Text(
                        tr(context, '导出 ZIP 备份', 'Export ZIP backup'),
                      ),
                      onTap: _busy ? null : _backup,
                    ),
                    const Divider(height: 1),
                    ListTile(
                      leading: const Icon(
                        Icons.settings_backup_restore_rounded,
                      ),
                      title: Text(tr(context, '从 ZIP 导入', 'Import from ZIP')),
                      subtitle: Text(
                        tr(
                          context,
                          '可导入原版 Moe Memos 本地备份',
                          'Supports local backups from Moe Memos',
                        ),
                      ),
                      onTap: _busy ? null : _restore,
                    ),
                  ],
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _ConnectDialog extends StatefulWidget {
  const _ConnectDialog(this.book);
  final Notebook book;
  @override
  State<_ConnectDialog> createState() => _ConnectDialogState();
}

class _ConnectDialogState extends State<_ConnectDialog> {
  final _url = TextEditingController();
  final _token = TextEditingController();
  bool _busy = false;
  bool _allowHttp = false;
  String? _error;

  @override
  void dispose() {
    _url.dispose();
    _token.dispose();
    super.dispose();
  }

  Future<void> _connect() async {
    if (_token.text.trim().isEmpty) {
      setState(() => _error = tr(context, '请输入访问令牌', 'Enter an access token'));
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final url = MemosApi.serverUri(_url.text);
      if (url.scheme == 'http' && !_allowHttp) {
        setState(
          () => _error = tr(
            context,
            '请确认允许 HTTP 连接',
            'Confirm that HTTP is allowed',
          ),
        );
        return;
      }
      await widget.book.connect(url.toString(), _token.text.trim());
      if (mounted) Navigator.pop(context);
    } catch (error) {
      if (!mounted) return;
      setState(
        () => _error = switch (error) {
          MemosException(status: 401 || 403) => tr(
            context,
            '访问令牌无效或已过期。',
            'The access token is invalid or expired.',
          ),
          MemosException(status: 404) => tr(
            context,
            '找不到支持的 Memos API。',
            'No compatible Memos API was found.',
          ),
          FormatException() => tr(
            context,
            '请输入完整的服务器地址。',
            'Enter the full server URL.',
          ),
          _ => tr(
            context,
            '连接失败。请检查服务器地址和网络。',
            'Connection failed. Check the server URL and network.',
          ),
        },
      );
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: !_busy,
    child: AlertDialog(
      title: Text(tr(context, '连接 Memos', 'Connect Memos')),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              tr(
                context,
                '在 Memos 的账号设置中创建访问令牌。',
                'Create an access token in your Memos account settings.',
              ),
            ),
            const SizedBox(height: 16),
            TextField(
              controller: _url,
              enabled: !_busy,
              keyboardType: TextInputType.url,
              onChanged: (_) => setState(() {}),
              decoration: InputDecoration(
                labelText: tr(context, '服务器地址', 'Server URL'),
                hintText: 'https://memos.example.net',
              ),
            ),
            const SizedBox(height: 8),
            TextField(
              controller: _token,
              enabled: !_busy,
              obscureText: true,
              autocorrect: false,
              enableSuggestions: false,
              decoration: InputDecoration(
                labelText: tr(context, '访问令牌', 'Access token'),
              ),
            ),
            if (_url.text.trimLeft().startsWith('http://'))
              CheckboxListTile(
                contentPadding: EdgeInsets.zero,
                value: _allowHttp,
                onChanged: _busy
                    ? null
                    : (value) => setState(() => _allowHttp = value == true),
                title: Text(
                  tr(context, '允许 HTTP 明文连接', 'Allow unencrypted HTTP'),
                ),
              ),
            if (_error != null)
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: Text(
                  _error!,
                  style: TextStyle(color: Theme.of(context).colorScheme.error),
                ),
              ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _busy ? null : () => Navigator.pop(context),
          child: Text(tr(context, '取消', 'Cancel')),
        ),
        FilledButton(
          onPressed: _busy ? null : _connect,
          child: Text(
            _busy
                ? tr(context, '连接中…', 'Connecting…')
                : tr(context, '连接', 'Connect'),
          ),
        ),
      ],
    ),
  );
}
