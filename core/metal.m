#import <Metal/Metal.h>

// Some sandboxed and headless hosts expose a Metal framework but no device.
// Probe it before handing ggml the GPU flag. Do not retain the probe buffers.
int ls_metal_available(void) {
    @autoreleasepool {
        id<MTLDevice> device = MTLCreateSystemDefaultDevice();
        if (!device) return 0;
        id<MTLBuffer> buffer = [device newBufferWithLength:65536 options:MTLResourceStorageModeShared];
        return buffer != nil;
    }
}
