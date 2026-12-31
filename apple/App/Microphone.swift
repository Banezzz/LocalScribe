import AVFoundation
import Foundation

/// A listening session owns a live tap. No samples enter the buffer until begin().
final class Microphone: @unchecked Sendable {
    private let guardLock = NSLock()
    private var engine: AVAudioEngine?
    private var samples: [Float]?
    private var peak: Float = 0
    private var epoch = UUID()
    private let limit = 120 * 16000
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
            peak = 0
        }
    }

    private func receive(_ buffer: AVAudioPCMBuffer, _ converter: AVAudioConverter, _ mono: AVAudioFormat) {
        guard let id = guardLock.withLock({ samples == nil ? nil : epoch }) else { return }
        // Reset the resampler at the first audio frame of each new request.
        if guardLock.withLock({ samples?.isEmpty == true }) { converter.reset() }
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
            for index in 0..<min(Int(dest.frameLength), limit - count) {
                let value = min(1, max(-1, channel[index]))
                samples?.append(value)
                peak = max(peak, abs(value))
            }
        }
    }

    func meter() -> (Double, Double) {
        guardLock.withLock {
            defer { peak *= 0.3 }
            return (Double(samples?.count ?? 0) / 16000, min(1, Double(peak) * 5))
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
