import 'dart:async';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../data/memo.dart';
import '../data/notebook.dart';
import 'markdown_view.dart';
import 'style.dart';

class MemoEditor extends StatefulWidget {
  const MemoEditor({
    super.key,
    required this.book,
    this.memo,
    this.sharedText,
    this.sharedFiles = const [],
  });
  final Notebook book;
  final Memo? memo;
  final String? sharedText;
  final List<PickedAttachment> sharedFiles;

  @override
  State<MemoEditor> createState() => _MemoEditorState();
}

class _MemoEditorState extends State<MemoEditor> with WidgetsBindingObserver {
  late final _text = TextEditingController(
    text: widget.memo?.content ?? widget.sharedText ?? '',
  );
  final _focus = FocusNode();
  late final _retained = [...?widget.memo?.attachments];
  late final _added = [...widget.sharedFiles];
  late final _defaultVisibility = widget.book.defaultVisibility;
  late final _autosave = widget.book.preferences.autosave;
  late Memo? _persisted = widget.memo;
  late String _visibility = widget.memo?.visibility ?? _defaultVisibility;
  bool _preview = false;
  bool _saving = false;
  bool _allowClose = false;
  Timer? _timer;
  Future<void>? _write;
  String? _saveError;

  bool get _changed =>
      _text.text != (_persisted?.content ?? '') ||
      _added.isNotEmpty ||
      _retained.length != (_persisted?.attachments.length ?? 0) ||
      _visibility != (_persisted?.visibility ?? _defaultVisibility);

  bool get _hasContent =>
      _text.text.trim().isNotEmpty || _retained.isNotEmpty || _added.isNotEmpty;
  bool get _attachmentsLocked => _writing || _saving;
  bool get _writing => _write != null;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _text.addListener(_scheduleAutosave);
    _scheduleAutosave();
  }

  void _scheduleAutosave() {
    if (!_autosave || _saving) return;
    _timer?.cancel();
    if (_changed) {
      _timer = Timer(const Duration(milliseconds: 600), () async {
        try {
          await _persist(syncNow: false);
        } catch (_) {
          // Keep the editor open for retry and show its save status.
        }
      });
    }
  }

  Future<void> _persist({required bool syncNow}) async {
    while (_write != null) {
      try {
        await _write;
      } catch (_) {
        // A fresh save can retry the failed write.
      }
    }
    if (!mounted || !_changed || (!_hasContent && _persisted == null)) return;
    final text = _text.text;
    final visibility = _visibility;
    final retained = [..._retained];
    final added = [..._added];
    final write = () async {
      if (!_hasContent && widget.memo == null) {
        await widget.book.change(_persisted!.id, delete: true);
        _persisted = null;
      } else {
        final memo = await widget.book.save(
          _persisted,
          text,
          visibility,
          retained,
          added,
          syncNow: syncNow,
        );
        _persisted = memo;
        _retained
          ..clear()
          ..addAll(memo.attachments);
        _added.removeWhere(added.contains);
      }
    }();
    setState(() {
      _write = write;
      _saveError = null;
    });
    try {
      await write;
    } catch (_) {
      if (mounted) {
        setState(
          () => _saveError = tr(
            context,
            '保存失败，点保存可重试',
            'Could not save. Tap Save to retry.',
          ),
        );
      }
      rethrow;
    } finally {
      _write = null;
      if (mounted) setState(() {});
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (_autosave && state == AppLifecycleState.paused && !_saving) {
      _timer?.cancel();
      unawaited(_persist(syncNow: true).catchError((Object _) {}));
    }
  }

  void _format(String prefix, [String suffix = '']) {
    final selection = _text.selection;
    final start = selection.isValid ? selection.start : _text.text.length;
    final end = selection.isValid ? selection.end : start;
    final selected = _text.text.substring(start, end);
    _text.value = TextEditingValue(
      text: _text.text.replaceRange(start, end, '$prefix$selected$suffix'),
      selection: TextSelection(
        baseOffset: start + prefix.length,
        extentOffset: end + prefix.length,
      ),
    );
    _focus.requestFocus();
  }

  Future<void> _attach() async {
    try {
      final result = await FilePicker.platform.pickFiles(allowMultiple: true);
      if (!mounted || result == null) return;
      if (result.files.any((file) => file.size > Notebook.maxAttachmentBytes)) {
        notice(
          context,
          tr(
            context,
            '单个附件最大 24 MB',
            'Each attachment must be 24 MB or smaller',
          ),
        );
      }
      setState(
        () => _added.addAll(
          result.files
              .where(
                (file) =>
                    file.path != null &&
                    file.size <= Notebook.maxAttachmentBytes,
              )
              .map((file) => PickedAttachment(file.name, file.path!)),
        ),
      );
      _scheduleAutosave();
    } catch (_) {
      if (mounted) {
        notice(context, tr(context, '无法读取附件', 'Could not read attachment'));
      }
    }
  }

  Future<void> _save() async {
    if (_saving || (!_autosave && !_hasContent)) return;
    _timer?.cancel();
    _focus.unfocus();
    setState(() => _saving = true);
    try {
      await _persist(syncNow: true);
      if (_autosave) unawaited(widget.book.sync());
      if (mounted) Navigator.pop(context);
    } catch (_) {
      if (!mounted) return;
      setState(() => _saving = false);
      notice(
        context,
        tr(
          context,
          '保存失败，请检查附件后重试。',
          'Save failed. Check the attachments and try again.',
        ),
      );
    }
  }

  Future<void> _discard() async {
    if (_saving) return;
    if (_autosave) {
      await _save();
      return;
    }
    final discard = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(tr(context, '放弃更改？', 'Discard changes?')),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: Text(tr(context, '继续编辑', 'Keep editing')),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: Text(tr(context, '放弃', 'Discard')),
          ),
        ],
      ),
    );
    if (discard == true && mounted) {
      setState(() => _allowClose = true);
      Navigator.pop(context);
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _timer?.cancel();
    _text.dispose();
    _focus.dispose();
    super.dispose();
  }

  @override
  Widget build(
    BuildContext context,
  ) => ValueListenableBuilder<TextEditingValue>(
    valueListenable: _text,
    builder: (context, value, _) => PopScope(
      canPop: _allowClose || (!_changed && !_saving && !_writing),
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop) _discard();
      },
      child: Scaffold(
        appBar: AppBar(
          leading: IconButton(
            tooltip: tr(context, '关闭', 'Close'),
            icon: const Icon(Icons.close_rounded),
            onPressed: _saving
                ? null
                : () => _changed || _writing
                      ? _discard()
                      : Navigator.pop(context),
          ),
          title: Text(
            widget.memo == null
                ? tr(context, '新笔记', 'New memo')
                : tr(context, '编辑笔记', 'Edit memo'),
          ),
          actions: [
            Padding(
              padding: const EdgeInsets.only(right: 16),
              child: FilledButton(
                onPressed:
                    _saving ||
                        (!_hasContent && !(_autosave && _persisted != null))
                    ? null
                    : _save,
                child: _saving
                    ? const SizedBox.square(
                        dimension: 16,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : Text(tr(context, '保存', 'Save')),
              ),
            ),
          ],
        ),
        body: SafeArea(
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 740),
              child: Column(
                children: [
                  Padding(
                    padding: const EdgeInsets.fromLTRB(20, 12, 20, 8),
                    child: Row(
                      children: [
                        Expanded(
                          child: SegmentedButton<bool>(
                            segments: [
                              ButtonSegment(
                                value: false,
                                icon: const Icon(Icons.edit_outlined),
                                label: Text(tr(context, '编辑', 'Write')),
                              ),
                              ButtonSegment(
                                value: true,
                                icon: const Icon(Icons.visibility_outlined),
                                label: Text(tr(context, '预览', 'Preview')),
                              ),
                            ],
                            selected: {_preview},
                            onSelectionChanged: _saving
                                ? null
                                : (mode) =>
                                      setState(() => _preview = mode.first),
                          ),
                        ),
                        if (widget.book.account != null) ...[
                          const SizedBox(width: 8),
                          PopupMenuButton<String>(
                            tooltip: visibilityLabel(context, _visibility),
                            enabled: !_saving,
                            initialValue: _visibility,
                            icon: Icon(
                              _visibility == 'PRIVATE'
                                  ? Icons.lock_outline
                                  : Icons.public,
                            ),
                            onSelected: (visibility) {
                              setState(() => _visibility = visibility);
                              _scheduleAutosave();
                            },
                            itemBuilder: (context) =>
                                [
                                      'PRIVATE',
                                      'PROTECTED',
                                      'PUBLIC',
                                      if (_visibility == 'SPACE') 'SPACE',
                                    ]
                                    .map(
                                      (item) => PopupMenuItem(
                                        value: item,
                                        child: Text(
                                          visibilityLabel(context, item),
                                        ),
                                      ),
                                    )
                                    .toList(),
                          ),
                        ],
                      ],
                    ),
                  ),
                  Expanded(
                    child: Padding(
                      padding: const EdgeInsets.fromLTRB(20, 8, 20, 12),
                      child: Card(
                        child: _preview
                            ? SizedBox.expand(
                                child: SingleChildScrollView(
                                  padding: const EdgeInsets.all(20),
                                  child: MemoMarkdown(
                                    value.text,
                                    onTask: _saving
                                        ? null
                                        : (index) => _text.text = toggleTask(
                                            value.text,
                                            index,
                                          ),
                                  ),
                                ),
                              )
                            : TextField(
                                controller: _text,
                                focusNode: _focus,
                                autofocus:
                                    widget.memo == null &&
                                    widget.sharedText == null,
                                readOnly: _saving,
                                keyboardType: TextInputType.multiline,
                                maxLines: null,
                                expands: true,
                                textAlignVertical: TextAlignVertical.top,
                                style: Theme.of(
                                  context,
                                ).textTheme.bodyLarge?.copyWith(height: 1.55),
                                decoration: InputDecoration(
                                  filled: false,
                                  contentPadding: const EdgeInsets.all(20),
                                  hintText: tr(
                                    context,
                                    '记下此刻的想法…',
                                    'What’s on your mind?',
                                  ),
                                ),
                              ),
                      ),
                    ),
                  ),
                  if (_retained.isNotEmpty || _added.isNotEmpty)
                    SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      padding: const EdgeInsets.symmetric(horizontal: 20),
                      child: Row(
                        spacing: 8,
                        children: [
                          for (final file in _retained)
                            InputChip(
                              label: Text(file.name),
                              onDeleted: _attachmentsLocked
                                  ? null
                                  : () {
                                      setState(() => _retained.remove(file));
                                      _scheduleAutosave();
                                    },
                            ),
                          for (final file in _added)
                            InputChip(
                              label: Text(file.name),
                              onDeleted: _attachmentsLocked
                                  ? null
                                  : () {
                                      setState(() => _added.remove(file));
                                      _scheduleAutosave();
                                    },
                            ),
                        ],
                      ),
                    ),
                  if (!_preview)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
                      child: Row(
                        children: [
                          IconButton(
                            tooltip: tr(context, '添加附件', 'Attach a file'),
                            onPressed: _attachmentsLocked ? null : _attach,
                            icon: const Icon(Icons.attach_file_rounded),
                          ),
                          IconButton(
                            tooltip: tr(context, '待办项', 'Checklist item'),
                            onPressed: _saving ? null : () => _format('- [ ] '),
                            icon: const Icon(Icons.checklist_rounded),
                          ),
                          IconButton(
                            tooltip: tr(context, '标题', 'Heading'),
                            onPressed: _saving ? null : () => _format('## '),
                            icon: const Icon(Icons.title_rounded),
                          ),
                          IconButton(
                            tooltip: tr(context, '粗体', 'Bold'),
                            onPressed: _saving
                                ? null
                                : () => _format('**', '**'),
                            icon: const Icon(Icons.format_bold_rounded),
                          ),
                          IconButton(
                            tooltip: tr(context, '标签', 'Tag'),
                            onPressed: _saving ? null : () => _format(' #'),
                            icon: const Icon(Icons.tag_rounded),
                          ),
                          IconButton(
                            tooltip: tr(context, '代码', 'Code'),
                            onPressed: _saving ? null : () => _format('`', '`'),
                            icon: const Icon(Icons.code_rounded),
                          ),
                        ],
                      ),
                    ),
                  if (_autosave)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 10),
                      child: Text(
                        _saveError ??
                            (_writing
                                ? tr(context, '正在保存…', 'Saving…')
                                : _changed
                                ? tr(context, '待保存', 'Waiting to save')
                                : tr(context, '自动保存已开启', 'Autosave enabled')),
                        style: Theme.of(context).textTheme.labelSmall,
                      ),
                    ),
                ],
              ),
            ),
          ),
        ),
      ),
    ),
  );
}
