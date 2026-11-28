import 'package:flutter/services.dart';

String operationError(Object error) {
  if (error is PlatformException) return error.message ?? error.code;
  return error.toString();
}
