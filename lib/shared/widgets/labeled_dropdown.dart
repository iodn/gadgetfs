import 'package:flutter/material.dart';

/// Controlled value: failed persistence must not leave an unsaved choice onscreen.
class LabeledDropdown<T> extends StatefulWidget {
  final T? value;
  final String label;
  final IconData? icon;
  final List<DropdownMenuItem<T>> items;
  final ValueChanged<T?>? onChanged;

  const LabeledDropdown({
    super.key,
    required this.value,
    required this.label,
    required this.items,
    required this.onChanged,
    this.icon,
  });

  @override
  State<LabeledDropdown<T>> createState() => _LabeledDropdownState<T>();
}

class _LabeledDropdownState<T> extends State<LabeledDropdown<T>> {
  final _focus = FocusNode();

  @override
  void initState() {
    super.initState();
    _focus.addListener(_focusChanged);
  }

  void _focusChanged() {
    if (mounted) setState(() {});
  }

  @override
  void dispose() {
    _focus.removeListener(_focusChanged);
    _focus.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => InputDecorator(
    isFocused: _focus.hasFocus,
    decoration: InputDecoration(
      labelText: widget.label,
      enabled: widget.onChanged != null && widget.items.isNotEmpty,
      prefixIcon: widget.icon == null ? null : Icon(widget.icon),
    ),
    child: DropdownButtonHideUnderline(
      child: DropdownButton<T>(
        value: widget.value,
        focusNode: _focus,
        isExpanded: true,
        isDense: true,
        itemHeight: null,
        items: widget.items,
        onChanged: widget.onChanged,
      ),
    ),
  );
}
