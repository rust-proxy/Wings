// The simulator archives carried over in Cronet 154.0.8037.49-2 still
// reference the timer-slack initializer for the unused kqueue pump.
namespace base {
class MessagePumpKqueue {
 public:
  static void InitializeFeatures();
};

__attribute__((weak)) void MessagePumpKqueue::InitializeFeatures() {}
}  // namespace base
