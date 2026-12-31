import AVFoundation
import Foundation

/// A listening session owns a live tap. No samples enter the buffer until begin().
final class Microphone: @unchecked Sendable {
    private let guardLock = NSLock()
    private var engine: AVAudioEngine?
    private var samples: [Float]?
    private var peak: Float = 0
    private var epoch = UUID()
    // At most one unread chunk. If inference falls behind, pause rather than
    // accumulating an unbounded queue or silently splicing over missing speech.
    private let limit = 30 * 16000
    private var total = 0
    private var paused = false
    private var needsReset = true
    private var saturated = false
    var isRunning: Bool { engine?.isRunning == true }

    static func permission() async -> Bool {
        #if os(iOS)
        return await AVAudioApplication.requestRecordPermission()
        #else
        return await AVCaptureDevice.requestAccess(for: .audio)
        #endif
    }

    func open() throws {
        if isRunning { return }
        close()
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .measurement, options: [.allowBluetooth, .defaultToSpeaker])
        try session.setActive(true)
        #endif
        let engine = AVAudioEngine()
        let node = engine.inputNode
        let input = node.outputFormat(forBus: 0)
        guard input.sampleRate > 0, input.channelCount > 0,
              let mono = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: 16000,
                                       channels: 1, interleaved: false),
              let converter = AVAudioConverter(from: input, to: mono) else {
            throw Failure("没有可用的麦克风")
        }
        self.engine = engine
        node.installTap(onBus: 0, bufferSize: 1024, format: input) { [weak self] buffer, _ in
            self?.receive(buffer, converter, mono)
        }
        try engine.start()
    }

    func begin() {
        guardLock.withLock {
            epoch = UUID()
            samples = []
            samples?.reserveCapacity(limit)
            total = 0
            paused = false
            saturated = false
            needsReset = true
            peak = 0
        }
    }

    private func receive(_ buffer: AVAudioPCMBuffer, _ converter: AVAudioConverter, _ mono: AVAudioFormat) {
        let frame: (UUID, Bool)? = guardLock.withLock {
            guard !paused, samples != nil else { return nil }
            defer { needsReset = false }
            return (epoch, needsReset)
        }
        guard let (id, reset) = frame else { return }
        if reset { converter.reset() }
        let capacity = AVAudioFrameCount(ceil(Double(buffer.frameLength) * 16000 / buffer.format.sampleRate)) + 128
        guard let dest = AVAudioPCMBuffer(pcmFormat: mono, frameCapacity: capacity) else { return }
        var used = false
        var error: NSError?
        let status = converter.convert(to: dest, error: &error) { _, flag in
            if used { flag.pointee = .noDataNow; return nil }
            used = true
            flag.pointee = .haveData
            return buffer
        }
        guard status != .error, let channel = dest.floatChannelData?[0] else { return }
        guardLock.withLock {
            guard epoch == id, let count = samples?.count else { return }
            let size = min(Int(dest.frameLength), limit - count, 1800 * 16000 - total)
            for index in 0..<size {
                let value = min(1, max(-1, channel[index]))
                samples?.append(value)
                peak = max(peak, abs(value))
            }
            total += size
            if count + size == limit { paused = true; saturated = true }
        }
    }

    func pause(_ value: Bool) {
        guardLock.withLock {
            epoch = UUID()
            paused = value
            needsReset = true
            if !value { saturated = false }
        }
    }

    func meter() -> (elapsed: Double, level: Double, buffered: Int, saturated: Bool) {
        guardLock.withLock {
            defer { peak *= 0.3 }
            return (Double(total) / 16000, min(1, Double(peak) * 5), samples?.count ?? 0, saturated)
        }
    }

    func drain() -> [Float] {
        // Keep the tap's reserved storage and copy only this tick's frames.
        return guardLock.withLock {
            guard samples != nil else { return [] }
            let chunk = samples!.withUnsafeBufferPointer { Array($0) }
            samples?.removeAll(keepingCapacity: true)
            return chunk
        }
    }

    func end() -> [Float] {
        guardLock.withLock {
            defer { epoch = UUID(); samples = nil; peak = 0 }
            return samples ?? []
        }
    }

    func close() {
        _ = end()
        if let engine {
            engine.stop()
            engine.inputNode.removeTap(onBus: 0)
            self.engine = nil
        }
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        #endif
    }
}
