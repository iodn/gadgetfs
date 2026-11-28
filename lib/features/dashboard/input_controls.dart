import 'dart:async';

import 'package:flutter/material.dart';

import '../../core/backend/gadget_backend.dart';
import '../../core/models/gadget_profile.dart';
import '../../core/models/keyboard_layouts.dart';
import '../../core/platform/operation_error.dart';
import '../../shared/widgets/labeled_dropdown.dart';

class GadgetInputControls extends StatefulWidget {
  final GadgetBackend backend;
  final GadgetProfile profile;
  final bool enabled;
  final Future<void> Function(int) onLayoutChanged;

  const GadgetInputControls({
    super.key,
    required this.backend,
    required this.profile,
    required this.enabled,
    required this.onLayoutChanged,
  });

  @override
  State<GadgetInputControls> createState() => _GadgetInputControlsState();
}

class _GadgetInputControlsState extends State<GadgetInputControls> {
  bool _mouse = false;

  @override
  Widget build(BuildContext context) {
    final role = widget.profile.roleType;
    final composite = role == GadgetRoleType.composite;
    final compact = MediaQuery.textScalerOf(context).scale(14) > 24;
    final keyboard = KeyboardControls(
      backend: widget.backend,
      enabled: widget.enabled && (!composite || !_mouse),
      layout: widget.profile.keyboardLayout,
      onLayoutChanged: widget.onLayoutChanged,
    );
    final mouse = MouseControls(
      backend: widget.backend,
      enabled: widget.enabled && (!composite || _mouse),
    );
    if (role != GadgetRoleType.keyboard &&
        role != GadgetRoleType.mouse &&
        !composite) {
      return ListTile(
        contentPadding: EdgeInsets.zero,
        leading: const Icon(Icons.usb),
        title: Text(gadgetRoleTypeToString(role).toUpperCase()),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (composite) ...[
          SegmentedButton<bool>(
            showSelectedIcon: false,
            segments: [
              ButtonSegment(
                value: false,
                icon: const Icon(Icons.keyboard_outlined),
                label: compact ? null : const Text('Keyboard'),
                tooltip: 'Keyboard',
              ),
              ButtonSegment(
                value: true,
                icon: const Icon(Icons.mouse_outlined),
                label: compact ? null : const Text('Mouse'),
                tooltip: 'Mouse',
              ),
            ],
            selected: {_mouse},
            onSelectionChanged: (selection) =>
                setState(() => _mouse = selection.single),
          ),
          const SizedBox(height: 16),
        ],
        if (composite)
          IndexedStack(index: _mouse ? 1 : 0, children: [keyboard, mouse])
        else if (role == GadgetRoleType.mouse)
          mouse
        else
          keyboard,
      ],
    );
  }
}

class KeyboardControls extends StatefulWidget {
  final GadgetBackend backend;
  final bool enabled;
  final int layout;
  final Future<void> Function(int) onLayoutChanged;

  const KeyboardControls({
    super.key,
    required this.backend,
    required this.enabled,
    required this.layout,
    required this.onLayoutChanged,
  });

  @override
  State<KeyboardControls> createState() => _KeyboardControlsState();
}

class _KeyboardControlsState extends State<KeyboardControls> {
  final _text = TextEditingController();
  bool _busy = false;
  bool _savingLayout = false;
  String? _error;
  String? _result;

  @override
  void initState() {
    super.initState();
    _text.addListener(_changed);
  }

  void _changed() {
    if (mounted)
      setState(() {
        _error = null;
        _result = null;
      });
  }

  @override
  void didUpdateWidget(covariant KeyboardControls oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.enabled && !widget.enabled && _busy) {
      unawaited(widget.backend.cancelKeyboardInput().catchError((Object _) {}));
    }
  }

  @override
  void dispose() {
    if (_busy)
      unawaited(widget.backend.cancelKeyboardInput().catchError((Object _) {}));
    _text.dispose();
    super.dispose();
  }

  Future<void> _run(Future<void> Function() operation) async {
    if (_busy || _savingLayout || !widget.enabled) return;
    setState(() {
      _busy = true;
      _error = null;
      _result = null;
    });
    try {
      await operation();
      if (mounted) setState(() => _result = 'Sent');
    } catch (error) {
      if (mounted) setState(() => _error = operationError(error));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _layout(int? value) async {
    if (value == null || _busy || _savingLayout) return;
    setState(() {
      _savingLayout = true;
      _error = null;
    });
    try {
      await widget.onLayoutChanged(value);
    } catch (error) {
      if (mounted) setState(() => _error = 'Could not save layout: $error');
    } finally {
      if (mounted) setState(() => _savingLayout = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final enabled = widget.enabled && !_busy && !_savingLayout;
    final layout = keyboardLayouts.containsKey(widget.layout)
        ? widget.layout
        : 0;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        LabeledDropdown<int>(
          value: layout,
          label: 'Host keyboard layout',
          items: [
            for (final entry in keyboardLayouts.entries)
              DropdownMenuItem(
                value: entry.key,
                child: Text(entry.value, overflow: TextOverflow.ellipsis),
              ),
          ],
          onChanged: _busy || _savingLayout ? null : _layout,
        ),
        const SizedBox(height: 16),
        TextField(
          key: const ValueKey('keyboard-text'),
          controller: _text,
          minLines: 3,
          maxLines: 6,
          maxLength: 8192,
          enabled: !_busy && !_savingLayout,
          autocorrect: false,
          enableSuggestions: false,
          smartQuotesType: SmartQuotesType.disabled,
          smartDashesType: SmartDashesType.disabled,
          decoration: const InputDecoration(
            labelText: 'Text',
            alignLabelWithHint: true,
          ),
        ),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            FilledButton.icon(
              onPressed: enabled && _text.text.isNotEmpty
                  ? () => _run(
                      () => widget.backend.testKeyboardText(
                        _text.text,
                        layout: layout,
                      ),
                    )
                  : null,
              icon: _busy
                  ? const SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  : const Icon(Icons.send_outlined),
              label: Text(_busy ? 'Sending' : 'Send text'),
            ),
            IconButton(
              tooltip: 'Clear text',
              onPressed: !_busy && !_savingLayout && _text.text.isNotEmpty
                  ? _text.clear
                  : null,
              icon: const Icon(Icons.clear),
            ),
            if (_busy)
              IconButton(
                tooltip: 'Cancel sending',
                onPressed: () async {
                  try {
                    await widget.backend.cancelKeyboardInput();
                  } catch (error) {
                    if (mounted) setState(() => _error = operationError(error));
                  }
                },
                icon: const Icon(Icons.stop_circle_outlined),
              ),
          ],
        ),
        const SizedBox(height: 8),
        Wrap(
          spacing: 4,
          runSpacing: 4,
          children: [
            for (final key in const {
              'ENTER': (Icons.keyboard_return, 'Enter'),
              'TAB': (Icons.keyboard_tab, 'Tab'),
              'BACKSPACE': (Icons.backspace_outlined, 'Backspace'),
              'ESC': (Icons.close, 'Escape'),
              'LEFT': (Icons.arrow_back, 'Left arrow'),
              'UP': (Icons.arrow_upward, 'Up arrow'),
              'DOWN': (Icons.arrow_downward, 'Down arrow'),
              'RIGHT': (Icons.arrow_forward, 'Right arrow'),
            }.entries)
              IconButton.outlined(
                tooltip: key.value.$2,
                onPressed: enabled
                    ? () => _run(() => widget.backend.testKeyboardKey(key.key))
                    : null,
                icon: Icon(key.value.$1),
              ),
            PopupMenuButton<String>(
              tooltip: 'More keys',
              enabled: enabled,
              onSelected: (key) => _run(
                () => key == 'CTRL_ALT_DEL'
                    ? widget.backend.testCtrlAltDel()
                    : widget.backend.testKeyboardKey(key),
              ),
              itemBuilder: (_) => const [
                PopupMenuItem(value: 'SPACE', child: Text('Space')),
                PopupMenuItem(value: 'DELETE', child: Text('Delete')),
                PopupMenuItem(
                  value: 'CTRL_ALT_DEL',
                  child: Text('Ctrl + Alt + Del'),
                ),
              ],
            ),
          ],
        ),
        if (_error != null) ...[
          const SizedBox(height: 12),
          Text(
            _error!,
            style: TextStyle(color: Theme.of(context).colorScheme.error),
          ),
        ],
        if (_result != null)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Semantics(liveRegion: true, child: Text(_result!)),
          ),
      ],
    );
  }
}

class MouseControls extends StatefulWidget {
  final GadgetBackend backend;
  final bool enabled;
  const MouseControls({
    super.key,
    required this.backend,
    required this.enabled,
  });

  @override
  State<MouseControls> createState() => _MouseControlsState();
}

class _MouseControlsState extends State<MouseControls>
    with WidgetsBindingObserver {
  Future<void> _tail = Future<void>.value();
  double _dx = 0, _dy = 0;
  bool _draining = false;
  bool _clicking = false;
  bool _closed = false;
  int _buttons = 0;
  int _inputEpoch = 0;
  String? _error;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  void _releaseAfterQueue() {
    final backend = widget.backend;
    _tail = _tail
        .then((_) => backend.testMouseMove(dx: 0, dy: 0, buttons: 0))
        .catchError((Object _) {});
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed && widget.enabled) {
      _inputEpoch++;
      _dx = 0;
      _dy = 0;
      _buttons = 0;
      _releaseAfterQueue();
      if (mounted) setState(() {});
    }
  }

  @override
  void didUpdateWidget(covariant MouseControls oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.enabled && !widget.enabled) {
      _inputEpoch++;
      _dx = 0;
      _dy = 0;
      _buttons = 0;
      _releaseAfterQueue();
    }
  }

  Future<void> _enqueue(Future<void> Function() action) {
    final epoch = _inputEpoch;
    final operation = _tail.then((_) async {
      if (!_closed && widget.enabled && epoch == _inputEpoch) await action();
    });
    _tail = operation.catchError((Object error) {
      if (_closed || epoch != _inputEpoch) return;
      _dx = 0;
      _dy = 0;
      if (mounted) setState(() => _error = operationError(error));
    });
    return _tail;
  }

  void _move(double dx, double dy) {
    if (!widget.enabled || _closed) return;
    _dx += dx * 2;
    _dy += dy * 2;
    if (_draining) return;
    _draining = true;
    final epoch = _inputEpoch;
    unawaited(
      _enqueue(() async {
        while (!_closed &&
            widget.enabled &&
            epoch == _inputEpoch &&
            (_dx.abs() >= 1 || _dy.abs() >= 1)) {
          final x = _dx.truncate().clamp(-127, 127);
          final y = _dy.truncate().clamp(-127, 127);
          _dx -= x;
          _dy -= y;
          await widget.backend.testMouseMove(dx: x, dy: y, buttons: _buttons);
        }
      }).whenComplete(() {
        _draining = false;
        if (!_closed && widget.enabled && (_dx.abs() >= 1 || _dy.abs() >= 1)) {
          _move(0, 0);
        }
      }),
    );
  }

  Future<void> _click(int button) async {
    if (_clicking || _buttons != 0 || !widget.enabled) return;
    setState(() => _clicking = true);
    await _enqueue(() async {
      try {
        await widget.backend.testMouseMove(dx: 0, dy: 0, buttons: button);
        await Future<void>.delayed(const Duration(milliseconds: 35));
      } finally {
        await widget.backend.testMouseMove(dx: 0, dy: 0, buttons: 0);
      }
    });
    if (mounted) setState(() => _clicking = false);
  }

  void _drag() {
    if (_clicking || !widget.enabled) return;
    final epoch = _inputEpoch;
    setState(() => _clicking = true);
    unawaited(
      _enqueue(() async {
        final next = _buttons == 0 ? 1 : 0;
        await widget.backend.testMouseMove(dx: 0, dy: 0, buttons: next);
        if (!_closed && widget.enabled && epoch == _inputEpoch) {
          _buttons = next;
        }
      }).whenComplete(() {
        if (mounted) setState(() => _clicking = false);
      }),
    );
  }

  @override
  void dispose() {
    _closed = true;
    _dx = 0;
    _dy = 0;
    WidgetsBinding.instance.removeObserver(this);
    if (widget.enabled || _buttons != 0 || _clicking) _releaseAfterQueue();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Semantics(
          label: 'Mouse touchpad',
          enabled: widget.enabled,
          child: ConstrainedBox(
            constraints: BoxConstraints(
              maxHeight: MediaQuery.sizeOf(context).height < 500 ? 140 : 240,
            ),
            child: AspectRatio(
              aspectRatio: 1.8,
              child: Material(
                color: cs.surfaceContainerHighest,
                borderRadius: BorderRadius.circular(8),
                child: InkWell(
                  borderRadius: BorderRadius.circular(8),
                  onTap: widget.enabled ? () => _click(1) : null,
                  child: GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onPanUpdate: widget.enabled
                        ? (details) => _move(details.delta.dx, details.delta.dy)
                        : null,
                    onPanEnd: widget.enabled ? (_) => _move(0, 0) : null,
                    child: Center(
                      child: Icon(
                        Icons.touch_app_outlined,
                        color: cs.onSurfaceVariant,
                        size: 32,
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 4,
          runSpacing: 4,
          children: [
            for (final item in const {
              'Move left': (-40, 0, Icons.arrow_back),
              'Move up': (0, -40, Icons.arrow_upward),
              'Move down': (0, 40, Icons.arrow_downward),
              'Move right': (40, 0, Icons.arrow_forward),
            }.entries)
              IconButton.outlined(
                tooltip: item.key,
                onPressed: widget.enabled
                    ? () => _enqueue(
                        () => widget.backend.testMouseMove(
                          dx: item.value.$1,
                          dy: item.value.$2,
                          buttons: _buttons,
                        ),
                      )
                    : null,
                icon: Icon(item.value.$3),
              ),
            IconButton.outlined(
              tooltip: 'Scroll up',
              onPressed: widget.enabled
                  ? () => _enqueue(
                      () => widget.backend.testMouseMove(
                        dx: 0,
                        dy: 0,
                        wheel: 1,
                        buttons: _buttons,
                      ),
                    )
                  : null,
              icon: const Icon(Icons.keyboard_double_arrow_up),
            ),
            IconButton.outlined(
              tooltip: 'Scroll down',
              onPressed: widget.enabled
                  ? () => _enqueue(
                      () => widget.backend.testMouseMove(
                        dx: 0,
                        dy: 0,
                        wheel: -1,
                        buttons: _buttons,
                      ),
                    )
                  : null,
              icon: const Icon(Icons.keyboard_double_arrow_down),
            ),
            IconButton.outlined(
              tooltip: 'Drag with left button',
              isSelected: _buttons == 1,
              onPressed: widget.enabled && !_clicking ? _drag : null,
              icon: const Icon(Icons.pan_tool_outlined),
              selectedIcon: const Icon(Icons.pan_tool),
            ),
          ],
        ),
        const SizedBox(height: 8),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            for (final entry in const {
              1: 'Left click',
              2: 'Right click',
              4: 'Middle click',
            }.entries)
              OutlinedButton(
                onPressed: widget.enabled && !_clicking && _buttons == 0
                    ? () => _click(entry.key)
                    : null,
                child: Text(entry.value),
              ),
          ],
        ),
        if (_error != null)
          Padding(
            padding: const EdgeInsets.only(top: 12),
            child: Text(_error!, style: TextStyle(color: cs.error)),
          ),
      ],
    );
  }
}
