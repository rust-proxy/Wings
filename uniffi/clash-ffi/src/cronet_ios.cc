// Cronet 154 builds MessagePumpIOSForIO on iOS, but base::features::Init
// still calls the timer-slack initializer for the unused kqueue pump.
namespace base {
class MessagePumpKqueue {
 public:
  static void InitializeFeatures();
};

__attribute__((weak)) void MessagePumpKqueue::InitializeFeatures() {}
}  // namespace base
