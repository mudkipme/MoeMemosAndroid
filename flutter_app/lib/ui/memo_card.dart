import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:intl/intl.dart';
import 'package:share_plus/share_plus.dart';

import '../data/memo.dart';
import '../data/notebook.dart';
import 'editor.dart';
import 'markdown_view.dart';
import 'style.dart';

enum _Action { edit, pin, archive, delete, share }

Future<void> editMemo(BuildContext context, Notebook book, [Memo? memo]) =>
    Navigator.of(context).push<void>(
      MaterialPageRoute(
        builder: (_) => MemoEditor(book: book, memo: memo),
      ),
    );

Future<void> _shareMemo(BuildContext context, Memo memo) async {
  final box = context.findRenderObject() as RenderBox?;
  try {
    await SharePlus.instance.share(
      ShareParams(
        text: memo.content,
        sharePositionOrigin: box == null
            ? null
            : box.localToGlobal(Offset.zero) & box.size,
      ),
    );
  } catch (_) {
    if (context.mounted) {
      notice(context, tr(context, '无法分享笔记', 'Could not share memo'));
    }
  }
}

class MemoCard extends StatelessWidget {
  const MemoCard({
    super.key,
    required this.memo,
    required this.book,
    this.readOnly = false,
    this.onTag,
  });
  final Memo memo;
  final Notebook book;
  final bool readOnly;
  final ValueChanged<String>? onTag;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final locale = Localizations.localeOf(context).toLanguageTag();
    final raw = memo.content.trim();
    final limit = raw.runes.take(360).toList();
    final snippet = String.fromCharCodes(limit);
    final clipped = raw.length > snippet.length;
    return Card(
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        onTap: () => Navigator.of(context).push<void>(
          MaterialPageRoute(
            builder: (_) =>
                _MemoDetails(book: book, memo: memo, readOnly: readOnly),
          ),
        ),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(18, 9, 12, 16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  if (memo.pinned)
                    Padding(
                      padding: const EdgeInsets.only(right: 7),
                      child: Icon(
                        Icons.push_pin_rounded,
                        color: colors.primary,
                        size: 15,
                      ),
                    ),
                  Expanded(
                    child: Text(
                      [
                        if (readOnly && memo.author != null) memo.author!,
                        DateFormat.MMMd(
                          locale,
                        ).add_Hm().format(memo.created.toLocal()),
                      ].join(' · '),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: Theme.of(context).textTheme.labelMedium?.copyWith(
                        color: colors.onSurfaceVariant,
                      ),
                    ),
                  ),
                  if (memo.pending)
                    Tooltip(
                      message: tr(context, '待同步', 'Waiting to sync'),
                      child: Icon(
                        Icons.cloud_upload_outlined,
                        color: colors.primary,
                        size: 17,
                      ),
                    ),
                  if (!readOnly)
                    _MemoMenu(book, memo)
                  else
                    const SizedBox(height: 36),
                ],
              ),
              if (raw.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.only(right: 6, bottom: 4),
                  child: ClipRect(
                    child: ConstrainedBox(
                      constraints: const BoxConstraints(maxHeight: 195),
                      child: SingleChildScrollView(
                        physics: const NeverScrollableScrollPhysics(),
                        child: MemoMarkdown(
                          clipped ? '$snippet…' : snippet,
                          onTask: readOnly
                              ? null
                              : (index) => _change(
                                  context,
                                  () => book.change(
                                    memo.id,
                                    content: toggleTask(memo.content, index),
                                  ),
                                ),
                        ),
                      ),
                    ),
                  ),
                ),
              if (memo.attachments.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.only(top: 8),
                  child: _AttachmentStrip(
                    book,
                    memo.attachments,
                    thumbnail: true,
                  ),
                ),
              if (memo.tags.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.only(top: 9),
                  child: Wrap(
                    spacing: 6,
                    runSpacing: 5,
                    children: [
                      for (final tag in memo.tags.take(4))
                        InkWell(
                          onTap: onTag == null ? null : () => onTag!(tag),
                          borderRadius: BorderRadius.circular(20),
                          child: DecoratedBox(
                            decoration: BoxDecoration(
                              color: colors.secondaryContainer.withValues(
                                alpha: .7,
                              ),
                              borderRadius: BorderRadius.circular(20),
                            ),
                            child: Padding(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 9,
                                vertical: 5,
                              ),
                              child: Text(
                                '#$tag',
                                overflow: TextOverflow.ellipsis,
                                style: Theme.of(context).textTheme.labelMedium
                                    ?.copyWith(
                                      color: colors.onSecondaryContainer,
                                    ),
                              ),
                            ),
                          ),
                        ),
                    ],
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

Future<void> _change(
  BuildContext context,
  Future<void> Function() change,
) async {
  try {
    await change();
  } catch (_) {
    if (context.mounted) {
      notice(context, tr(context, '无法更新笔记', 'Could not update memo'));
    }
  }
}

class _MemoMenu extends StatelessWidget {
  const _MemoMenu(this.book, this.memo, {this.closeAfterDelete = false});
  final Notebook book;
  final Memo memo;
  final bool closeAfterDelete;

  Future<void> _handle(BuildContext context, _Action action) async {
    switch (action) {
      case _Action.edit:
        await editMemo(context, book, memo);
      case _Action.pin:
        await _change(
          context,
          () => book.change(memo.id, pinned: !memo.pinned),
        );
      case _Action.archive:
        await _change(
          context,
          () => book.change(memo.id, archived: !memo.archived),
        );
      case _Action.share:
        await _shareMemo(context, memo);
      case _Action.delete:
        final hasServer = book.account != null;
        final deleteFromServer = hasServer && book.preferences.syncDeletions;
        final confirmed = await showDialog<bool>(
          context: context,
          builder: (context) => AlertDialog(
            title: Text(tr(context, '删除这条笔记？', 'Delete this memo?')),
            content: hasServer
                ? Text(
                    deleteFromServer
                        ? tr(
                            context,
                            '这条笔记也会在服务器上删除。',
                            'This memo will also be deleted from the server.',
                          )
                        : tr(
                            context,
                            '只从本机移除这条笔记，服务器上的副本会保留。',
                            'This removes the memo from this device and keeps the server copy.',
                          ),
                  )
                : null,
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context),
                child: Text(tr(context, '取消', 'Cancel')),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(context, true),
                child: Text(tr(context, '删除', 'Delete')),
              ),
            ],
          ),
        );
        if (confirmed != true || !context.mounted) return;
        await _change(context, () async {
          await book.change(
            memo.id,
            delete: true,
            deleteFromServer: deleteFromServer,
          );
          if (closeAfterDelete && context.mounted) Navigator.pop(context);
        });
    }
  }

  @override
  Widget build(BuildContext context) => PopupMenuButton<_Action>(
    tooltip: tr(context, '笔记操作', 'Memo actions'),
    icon: const Icon(Icons.more_horiz_rounded),
    onSelected: (action) => _handle(context, action),
    itemBuilder: (context) {
      PopupMenuItem<_Action> item(
        _Action action,
        IconData icon,
        String zh,
        String en,
      ) => PopupMenuItem(
        value: action,
        child: Row(
          spacing: 12,
          children: [
            Icon(icon, size: 19),
            Flexible(child: Text(tr(context, zh, en))),
          ],
        ),
      );
      return [
        item(_Action.edit, Icons.edit_outlined, '编辑', 'Edit'),
        memo.pinned
            ? item(_Action.pin, Icons.push_pin_outlined, '取消置顶', 'Unpin')
            : item(_Action.pin, Icons.push_pin_outlined, '置顶', 'Pin'),
        memo.archived
            ? item(
                _Action.archive,
                Icons.unarchive_outlined,
                '恢复到时间线',
                'Move to timeline',
              )
            : item(_Action.archive, Icons.archive_outlined, '归档', 'Archive'),
        if (memo.content.trim().isNotEmpty)
          item(_Action.share, Icons.ios_share_rounded, '分享文本', 'Share text'),
        item(_Action.delete, Icons.delete_outline, '删除', 'Delete'),
      ];
    },
  );
}

class _MemoDetails extends StatelessWidget {
  const _MemoDetails({
    required this.book,
    required this.memo,
    required this.readOnly,
  });
  final Notebook book;
  final Memo memo;
  final bool readOnly;

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: book,
    builder: (context, _) {
      final current = readOnly
          ? memo
          : book.memos
                .where((item) => item.id == memo.id && !item.deleted)
                .firstOrNull;
      final locale = Localizations.localeOf(context).toLanguageTag();
      return Scaffold(
        appBar: AppBar(
          title: Text(tr(context, '笔记详情', 'Memo')),
          actions: [
            if (current != null && !readOnly) ...[
              IconButton(
                tooltip: tr(context, '编辑', 'Edit'),
                onPressed: () => editMemo(context, book, current),
                icon: const Icon(Icons.edit_outlined),
              ),
              _MemoMenu(book, current, closeAfterDelete: true),
            ],
            if (readOnly && memo.content.trim().isNotEmpty)
              IconButton(
                tooltip: tr(context, '分享', 'Share'),
                onPressed: () => _shareMemo(context, memo),
                icon: const Icon(Icons.ios_share_rounded),
              ),
          ],
        ),
        body: current == null
            ? Center(child: Text(tr(context, '笔记已移除', 'Memo removed')))
            : Center(
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 760),
                  child: ListView(
                    padding: const EdgeInsets.all(20),
                    children: [
                      Text(
                        [
                          DateFormat.yMMMd(
                            locale,
                          ).add_Hm().format(current.created.toLocal()),
                          if (readOnly && current.author != null)
                            current.author!,
                          if (book.account != null)
                            visibilityLabel(context, current.visibility),
                        ].join(' · '),
                        style: Theme.of(context).textTheme.labelLarge,
                      ),
                      const SizedBox(height: 16),
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(20),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            spacing: 14,
                            children: [
                              if (current.content.isNotEmpty)
                                MemoMarkdown(
                                  current.content,
                                  selectable: true,
                                  onTask: readOnly
                                      ? null
                                      : (i) => _change(
                                          context,
                                          () => book.change(
                                            current.id,
                                            content: toggleTask(
                                              current.content,
                                              i,
                                            ),
                                          ),
                                        ),
                                ),
                              if (current.attachments.isNotEmpty)
                                _AttachmentStrip(book, current.attachments),
                              if (current.location case {
                                'placeholder': String name,
                              } when name.isNotEmpty)
                                Row(
                                  spacing: 8,
                                  children: [
                                    const Icon(Icons.place_outlined),
                                    Flexible(child: Text(name)),
                                  ],
                                ),
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
      );
    },
  );
}

class _AttachmentStrip extends StatelessWidget {
  const _AttachmentStrip(this.book, this.files, {this.thumbnail = false});
  final Notebook book;
  final List<Attachment> files;
  final bool thumbnail;

  Future<void> _save(BuildContext context, Attachment file) async {
    try {
      final bytes = await book.download(file);
      await FilePicker.platform.saveFile(fileName: file.name, bytes: bytes);
    } catch (_) {
      if (context.mounted) {
        notice(context, tr(context, '无法保存附件', 'Could not save attachment'));
      }
    }
  }

  @override
  Widget build(BuildContext context) => Wrap(
    spacing: 8,
    runSpacing: 8,
    children: [
      for (final file in thumbnail ? files.take(3) : files)
        if (file.isImage && (file.path != null || file.url != null))
          GestureDetector(
            onTap: () => Navigator.push<void>(
              context,
              MaterialPageRoute(
                builder: (context) => Scaffold(
                  appBar: AppBar(
                    title: Text(file.name),
                    actions: [
                      IconButton(
                        tooltip: tr(context, '保存附件', 'Save attachment'),
                        onPressed: () => _save(context, file),
                        icon: const Icon(Icons.download_rounded),
                      ),
                    ],
                  ),
                  body: Center(
                    child: InteractiveViewer(
                      child: _image(file, fit: BoxFit.contain),
                    ),
                  ),
                ),
              ),
            ),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(12),
              child: SizedBox(
                width: thumbnail ? 72 : 124,
                height: thumbnail ? 60 : 100,
                child: _image(file),
              ),
            ),
          )
        else
          ActionChip(
            avatar: const Icon(Icons.attach_file_rounded, size: 16),
            label: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 158),
              child: Text(file.name, overflow: TextOverflow.ellipsis),
            ),
            onPressed: () => _save(context, file),
          ),
    ],
  );

  Widget _image(Attachment file, {BoxFit fit = BoxFit.cover}) {
    if (file.path case final path? when book.file(path).existsSync()) {
      return Image.file(
        book.file(path),
        fit: fit,
        semanticLabel: file.name,
        errorBuilder: (_, _, _) => const Icon(Icons.broken_image_outlined),
      );
    }
    return _RemoteImage(book: book, file: file, fit: fit);
  }
}

class _RemoteImage extends StatefulWidget {
  const _RemoteImage({
    required this.book,
    required this.file,
    required this.fit,
  });
  final Notebook book;
  final Attachment file;
  final BoxFit fit;
  @override
  State<_RemoteImage> createState() => _RemoteImageState();
}

class _RemoteImageState extends State<_RemoteImage> {
  late Future<Uint8List> _data = widget.book.download(widget.file);
  @override
  void didUpdateWidget(covariant _RemoteImage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.file.url != widget.file.url) {
      _data = widget.book.download(widget.file);
    }
  }

  @override
  Widget build(BuildContext context) => FutureBuilder<Uint8List>(
    future: _data,
    builder: (context, snapshot) {
      if (snapshot.hasError) return const Icon(Icons.broken_image_outlined);
      final data = snapshot.data;
      if (data == null) {
        return const Center(
          child: SizedBox.square(
            dimension: 16,
            child: CircularProgressIndicator(strokeWidth: 2),
          ),
        );
      }
      return Image.memory(
        data,
        fit: widget.fit,
        semanticLabel: widget.file.name,
        errorBuilder: (_, _, _) => const Icon(Icons.broken_image_outlined),
      );
    },
  );
}
