import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../data/backup.dart';
import '../data/memo.dart';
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

  Future<void> _editNavigation() async {
    final selected = book.navigationTabs.toSet();
    final tabs = await showDialog<Set<NotebookTab>>(
      context: context,
      builder: (context) => StatefulBuilder(
        builder: (context, setDialogState) => AlertDialog(
          title: Text(tr(context, '底部菜单', 'Bottom menu')),
          scrollable: true,
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                tr(
                  context,
                  '选择要显示的页面，至少保留一项。',
                  'Choose which pages to show. Keep at least one.',
                ),
              ),
              const SizedBox(height: 8),
              for (final tab in NotebookTab.values)
                CheckboxListTile(
                  contentPadding: EdgeInsets.zero,
                  title: Text(tab.label(context)),
                  secondary: Icon(tab.icon),
                  value: selected.contains(tab),
                  onChanged: selected.length == 1 && selected.contains(tab)
                      ? null
                      : (checked) => setDialogState(() {
                          if (checked == true) {
                            selected.add(tab);
                          } else {
                            selected.remove(tab);
                          }
                        }),
                ),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: Text(tr(context, '取消', 'Cancel')),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, selected),
              child: Text(tr(context, '保存', 'Save')),
            ),
          ],
        ),
      ),
    );
    if (tabs != null && mounted) await _run(() => book.setNavigationTabs(tabs));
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
                ],
              ),
            ),
            const SizedBox(height: 24),
            Text(
              tr(context, '界面', 'Appearance'),
              style: Theme.of(context).textTheme.titleLarge,
            ),
            const SizedBox(height: 12),
            Card(
              child: ListTile(
                leading: const Icon(Icons.space_dashboard_outlined),
                title: Text(tr(context, '底部菜单', 'Bottom menu')),
                subtitle: Text(
                  book.navigationTabs
                      .map((tab) => tab.label(context))
                      .join(' · '),
                ),
                trailing: const Icon(Icons.chevron_right),
                onTap: _busy ? null : _editNavigation,
              ),
            ),
            const SizedBox(height: 24),
            Text(
              tr(context, '编辑与搜索', 'Editing and search'),
              style: Theme.of(context).textTheme.titleLarge,
            ),
            const SizedBox(height: 12),
            Card(
              child: Column(
                children: [
                  SwitchListTile(
                    secondary: const Icon(Icons.save_outlined),
                    title: Text(tr(context, '自动保存', 'Autosave')),
                    subtitle: Text(
                      tr(
                        context,
                        '编辑时保存到设备，并在后台同步',
                        'Save changes on this device while editing and sync in the background',
                      ),
                    ),
                    value: book.preferences.autosave,
                    onChanged: _busy
                        ? null
                        : (value) =>
                              _run(() => book.setPreferences(autosave: value)),
                  ),
                  SwitchListTile(
                    secondary: const Icon(Icons.manage_search_rounded),
                    title: Text(
                      tr(
                        context,
                        '搜索包含归档笔记',
                        'Include archived memos in search',
                      ),
                    ),
                    value: book.preferences.searchArchived,
                    onChanged: _busy
                        ? null
                        : (value) => _run(
                            () => book.setPreferences(searchArchived: value),
                          ),
                  ),
                ],
              ),
            ),
            if (book.account case final account?) ...[
              const SizedBox(height: 24),
              Text(
                tr(context, '服务器与同步', 'Server and sync'),
                style: Theme.of(context).textTheme.titleLarge,
              ),
              const SizedBox(height: 12),
              Card(
                child: Column(
                  children: [
                    ListTile(
                      leading: const Icon(Icons.dns_outlined),
                      title: Text(account.label),
                      subtitle: Text(
                        [
                          account.url,
                          if (book.serverInfo?.version case final version?)
                            'Memos $version',
                          if (book.certificateName case final name?)
                            tr(
                              context,
                              '客户端证书 $name',
                              'Client certificate $name',
                            ),
                        ].join('\n'),
                      ),
                      trailing: const Icon(Icons.edit_outlined),
                      onTap: _busy
                          ? null
                          : () => showDialog<void>(
                              context: context,
                              builder: (_) =>
                                  _ConnectDialog(book, existing: account),
                            ),
                    ),
                    ListTile(
                      leading: const Icon(Icons.visibility_outlined),
                      title: Text(
                        tr(
                          context,
                          '新笔记默认可见性',
                          'Default visibility for new memos',
                        ),
                      ),
                      subtitle: Text(
                        book.preferences.visibility == null
                            ? tr(
                                context,
                                '跟随服务器 · ${visibilityLabel(context, book.defaultVisibility)}',
                                'Use server setting · ${visibilityLabel(context, book.defaultVisibility)}',
                              )
                            : visibilityLabel(context, book.defaultVisibility),
                      ),
                      trailing: PopupMenuButton<String>(
                        tooltip: tr(
                          context,
                          '设置默认可见性',
                          'Set default visibility',
                        ),
                        enabled: !_busy,
                        initialValue: book.preferences.visibility ?? 'SERVER',
                        onSelected: (value) =>
                            _run(() => book.setPreferences(visibility: value)),
                        itemBuilder: (context) => [
                          PopupMenuItem(
                            value: 'SERVER',
                            child: Text(
                              tr(context, '跟随服务器', 'Use server setting'),
                            ),
                          ),
                          for (final value in [
                            'PRIVATE',
                            'PROTECTED',
                            'PUBLIC',
                          ])
                            PopupMenuItem(
                              value: value,
                              child: Text(visibilityLabel(context, value)),
                            ),
                        ],
                      ),
                    ),
                    SwitchListTile(
                      secondary: const Icon(Icons.delete_outline_rounded),
                      title: Text(
                        tr(context, '同步删除到服务器', 'Delete on server too'),
                      ),
                      subtitle: Text(
                        tr(
                          context,
                          '关闭后只从此设备移除，服务器保留笔记。',
                          'When off, deleted memos are removed from this device and kept on the server.',
                        ),
                      ),
                      value: book.preferences.syncDeletions,
                      onChanged: _busy
                          ? null
                          : (value) => _run(
                              () => book.setPreferences(syncDeletions: value),
                            ),
                    ),
                    ListTile(
                      leading: const Icon(Icons.sync_rounded),
                      title: Text(tr(context, '立即同步', 'Sync now')),
                      subtitle: Text(
                        book.syncError != null
                            ? tr(
                                context,
                                '同步失败 · ${book.pending} 条待同步',
                                'Sync failed · ${book.pending} pending',
                              )
                            : book.lastSync == null
                            ? tr(
                                context,
                                '${book.pending} 条待同步',
                                '${book.pending} pending',
                              )
                            : tr(
                                context,
                                '上次同步 ${MaterialLocalizations.of(context).formatTimeOfDay(TimeOfDay.fromDateTime(book.lastSync!))}',
                                'Last synced ${MaterialLocalizations.of(context).formatTimeOfDay(TimeOfDay.fromDateTime(book.lastSync!))}',
                              ),
                      ),
                      onTap: _busy || book.syncing ? null : book.sync,
                      trailing: book.syncing
                          ? const SizedBox.square(
                              dimension: 20,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : null,
                    ),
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
            ],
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
  const _ConnectDialog(this.book, {this.existing});
  final Notebook book;
  final Account? existing;
  @override
  State<_ConnectDialog> createState() => _ConnectDialogState();
}

class _ConnectDialogState extends State<_ConnectDialog> {
  late final _url = TextEditingController(text: widget.existing?.url);
  late final _label = TextEditingController(text: widget.existing?.label);
  final _token = TextEditingController();
  final _certificatePassword = TextEditingController();
  PickedAttachment? _certificate;
  bool _removeCertificate = false;
  bool _busy = false;
  late bool _allowHttp = widget.existing?.url.startsWith('http://') == true;
  String? _error;

  @override
  void dispose() {
    _url.dispose();
    _label.dispose();
    _token.dispose();
    _certificatePassword.dispose();
    super.dispose();
  }

  Future<void> _connect() async {
    if (_token.text.trim().isEmpty && widget.existing == null) {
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
      final certificate = _certificate;
      await widget.book.connect(
        url.toString(),
        _token.text.trim(),
        label: _label.text,
        existing: widget.existing,
        removeCertificate: _removeCertificate,
        certificate: certificate == null
            ? null
            : ClientCertificate(
                certificate.name,
                await File(certificate.path).readAsBytes(),
                _certificatePassword.text,
              ),
      );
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
          FormatException(message: 'account-changed') => tr(
            context,
            '这枚令牌属于其他账号，请另行连接。',
            'This token belongs to another account. Add it separately.',
          ),
          FormatException(message: 'certificate-https') => tr(
            context,
            '客户端证书需要 HTTPS 连接。',
            'Client certificates require HTTPS.',
          ),
          TlsException() => tr(
            context,
            'TLS 连接失败，请检查证书、密码和服务器配置。',
            'TLS connection failed. Check the certificate, password, and server configuration.',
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

  Future<void> _pickCertificate() async {
    try {
      final result = await FilePicker.platform.pickFiles(
        type: FileType.custom,
        allowedExtensions: ['p12', 'pfx'],
      );
      if (!mounted || result == null) return;
      final file = result.files.single;
      final path = file.path;
      if (path == null || file.size > 256 * 1024) throw const FormatException();
      setState(() {
        _certificate = PickedAttachment(file.name, path);
        _removeCertificate = false;
        _certificatePassword.clear();
      });
    } catch (_) {
      if (mounted) {
        setState(
          () => _error = tr(
            context,
            '无法读取证书，请选择不超过 256 KB 的 PKCS#12 文件。',
            'Choose a PKCS#12 certificate up to 256 KB.',
          ),
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: !_busy,
    child: AlertDialog(
      title: Text(
        widget.existing == null
            ? tr(context, '连接 Memos', 'Connect Memos')
            : tr(context, '编辑服务器连接', 'Edit server connection'),
      ),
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
              controller: _label,
              enabled: !_busy,
              decoration: InputDecoration(
                labelText: tr(context, '账号名称（可选）', 'Account name (optional)'),
              ),
            ),
            const SizedBox(height: 8),
            TextField(
              controller: _url,
              enabled: !_busy && widget.existing == null,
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
                labelText: widget.existing == null
                    ? tr(context, '访问令牌', 'Access token')
                    : tr(
                        context,
                        '新访问令牌（留空则保留）',
                        'New access token (leave blank to keep)',
                      ),
              ),
            ),
            if (widget.existing == null &&
                _url.text.trimLeft().startsWith('http://'))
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
            const SizedBox(height: 10),
            TextButton.icon(
              onPressed: _busy ? null : _pickCertificate,
              icon: const Icon(Icons.verified_user_outlined),
              label: Text(
                _certificate?.name ??
                    (widget.existing != null && !_removeCertificate
                        ? widget.book.certificateName
                        : null) ??
                    tr(
                      context,
                      '选择客户端证书（可选）',
                      'Choose client certificate (optional)',
                    ),
              ),
            ),
            if (_certificate != null)
              TextField(
                controller: _certificatePassword,
                obscureText: true,
                enabled: !_busy,
                decoration: InputDecoration(
                  labelText: tr(context, '证书密码', 'Certificate password'),
                ),
              ),
            if (_certificate != null ||
                (widget.existing != null &&
                    widget.book.certificateName != null &&
                    !_removeCertificate))
              TextButton(
                onPressed: _busy
                    ? null
                    : () => setState(() {
                        _certificate = null;
                        _removeCertificate = true;
                        _certificatePassword.clear();
                      }),
                child: Text(tr(context, '移除证书', 'Remove certificate')),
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
                : widget.existing == null
                ? tr(context, '连接', 'Connect')
                : tr(context, '保存', 'Save'),
          ),
        ),
      ],
    ),
  );
}
