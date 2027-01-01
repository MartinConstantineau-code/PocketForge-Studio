import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/src/platform/android_capability_api.g.dart',
    kotlinOut: 'android/app/src/main/kotlin/com/pocketforge/studio_flutter/AndroidCapabilityApi.g.kt',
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

class OperationStatus {
  OperationStatus({
    required this.operationId,
    required this.active,
    required this.cancelled,
  });

  final String operationId;
  final bool active;
  final bool cancelled;
}

@HostApi()
abstract class AndroidCapabilityApi {
  PlatformCapability getPlatformCapability();

  String beginCancellableOperation(String operationId);

  bool cancelOperation(String operationId);

  OperationStatus operationStatus(String operationId);

  /// Throws a typed PlatformException when a capability is not supported.
  void requireCapability(String capability);
}
