import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/src/platform/android_capability_api.g.dart',
    kotlinOut:
        'android/app/src/main/kotlin/com/pocketforge/studio_flutter/AndroidCapabilityApi.g.kt',
    kotlinOptions: KotlinOptions(package: 'com.pocketforge.studio_flutter'),
  ),
)
class PlatformCapability {
  PlatformCapability({
    required this.platform,
    required this.secureKeyStore,
    required this.scopedFilesystem,
    required this.backgroundExecution,
    required this.nativeCompilation,
    required this.limitation,
  });

  final String platform;
  final bool secureKeyStore;
  final bool scopedFilesystem;
  final bool backgroundExecution;
  final bool nativeCompilation;
  final String limitation;
}

enum NativeOperationState {
  missing,
  running,
  completed,
  cancelled,
  expired,
  cancelledBeforeStart,
}

class OperationStatus {
  OperationStatus({
    required this.operationId,
    required this.state,
    required this.active,
    required this.cancelled,
    required this.retained,
  });

  final String operationId;
  final NativeOperationState state;
  final bool active;
  final bool cancelled;
  final bool retained;
}

@HostApi()
abstract class AndroidCapabilityApi {
  PlatformCapability getPlatformCapability();

  /// Starts a unique bounded operation lifecycle. Duplicate retained or active IDs conflict.
  String beginCancellableOperation(String operationId);

  /// Marks a running operation completed. Returns false when completion lost the lifecycle race.
  bool completeOperation(String operationId);

  /// Cancels an operation. Unknown IDs become cancelled-before-start tombstones.
  bool cancelOperation(String operationId);

  OperationStatus operationStatus(String operationId);

  /// Removes terminal operation records. Active operations are never removed by cleanup.
  int cleanupFinishedOperations();

  /// Expires running operations whose bounded lifetime elapsed and returns the count.
  int expireStaleOperations();

  /// Throws a typed PlatformException when a capability is not supported.
  void requireCapability(String capability);
}
