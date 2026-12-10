// Velum macOS Native Helper (Apache-2.0 / MIT — Apple system frameworks only)
// Subcommands:
//   permissions [--request-mic] [--request-screen] [--open-settings]
//   audio-devices
//   capture --output <wavPath> [--mic-only] [--system-only] [--device <uid>]
//   keychain get <key> | set <key> | delete <key> | remove-prefix <prefix> | contains <key>
//   calendar --around-ms <epochMs>
//   detect-meeting

import AppKit
import AVFoundation
import CoreAudio
import EventKit
import Foundation
import ScreenCaptureKit
import Security

private let keychainService = "dev.velum.app"

// MARK: - JSON helper

private func printJson(_ dict: [String: Any]) {
    if let data = try? JSONSerialization.data(withJSONObject: dict, options: []),
       let str = String(data: data, encoding: .utf8) {
        print(str)
        fflush(stdout)
    }
}

private func printJsonArray(_ arr: [[String: Any]]) {
    if let data = try? JSONSerialization.data(withJSONObject: arr, options: []),
       let str = String(data: data, encoding: .utf8) {
        print(str)
        fflush(stdout)
    }
}

// MARK: - Permissions

private func micStatusString() -> String {
    switch AVCaptureDevice.authorizationStatus(for: .audio) {
    case .authorized: return "authorized"
    case .denied: return "denied"
    case .restricted: return "restricted"
    case .notDetermined: return "notDetermined"
    @unknown default: return "unknown"
    }
}

private func calendarStatusString() -> String {
    let status = EKEventStore.authorizationStatus(for: .event)
    if #available(macOS 14.0, *) {
        switch status {
        case .fullAccess, .authorized: return "authorized"
        case .writeOnly: return "writeOnly"
        case .denied: return "denied"
        case .restricted: return "restricted"
        case .notDetermined: return "notDetermined"
        @unknown default: return "unknown"
        }
    } else {
        switch status {
        case .authorized: return "authorized"
        case .denied: return "denied"
        case .restricted: return "restricted"
        case .notDetermined: return "notDetermined"
        default: return "unknown"
        }
    }
}

private func runPermissions(_ args: [String]) {
    if args.contains("--request-mic") {
        let sem = DispatchSemaphore(value: 0)
        AVCaptureDevice.requestAccess(for: .audio) { _ in sem.signal() }
        _ = sem.wait(timeout: .now() + 30)
    }
    if args.contains("--request-screen") {
        _ = CGRequestScreenCaptureAccess()
    }
    if args.contains("--open-settings") {
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture") {
            NSWorkspace.shared.open(url)
        }
    }
    printJson([
        "mic": micStatusString(),
        "screenAudio": CGPreflightScreenCaptureAccess(),
        "calendar": calendarStatusString(),
    ])
}

// MARK: - CoreAudio Devices & Mic Activity

private func listInputAudioDevices() -> [[String: Any]] {
    var propAddress = AudioObjectPropertyAddress(
        mSelector: kAudioHardwarePropertyDevices,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain
    )
    var dataSize: UInt32 = 0
    guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &propAddress, 0, nil, &dataSize) == noErr else {
        return []
    }
    let count = Int(dataSize) / MemoryLayout<AudioDeviceID>.size
    var deviceIds = [AudioDeviceID](repeating: 0, count: count)
    guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &propAddress, 0, nil, &dataSize, &deviceIds) == noErr else {
        return []
    }

    var defaultId: AudioDeviceID = 0
    var defaultSize = UInt32(MemoryLayout<AudioDeviceID>.size)
    var defaultAddr = AudioObjectPropertyAddress(
        mSelector: kAudioHardwarePropertyDefaultInputDevice,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain
    )
    AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &defaultAddr, 0, nil, &defaultSize, &defaultId)

    var result: [[String: Any]] = []
    for devId in deviceIds {
        var streamAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyStreams,
            mScope: kAudioDevicePropertyScopeInput,
            mElement: kAudioObjectPropertyElementMain
        )
        var streamSize: UInt32 = 0
        if AudioObjectGetPropertyDataSize(devId, &streamAddr, 0, nil, &streamSize) != noErr || streamSize == 0 {
            continue
        }
        let name = audioDeviceStringProperty(devId, kAudioDevicePropertyDeviceNameCFString) ?? "Input \(devId)"
        let uid = audioDeviceStringProperty(devId, kAudioDevicePropertyDeviceUID) ?? "\(devId)"
        result.append([
            "id": uid,
            "name": name,
            "isDefault": devId == defaultId,
        ])
    }
    return result
}

private func audioDeviceStringProperty(_ devId: AudioDeviceID, _ selector: AudioObjectPropertySelector) -> String? {
    var addr = AudioObjectPropertyAddress(
        mSelector: selector,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain
    )
    var cfStr: Unmanaged<CFString>?
    var size = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
    let status = AudioObjectGetPropertyData(devId, &addr, 0, nil, &size, &cfStr)
    guard status == noErr, let str = cfStr?.takeRetainedValue() as String? else { return nil }
    return str
}

private func isAnyMicRunning() -> Bool {
    var propAddress = AudioObjectPropertyAddress(
        mSelector: kAudioHardwarePropertyDevices,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain
    )
    var dataSize: UInt32 = 0
    guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &propAddress, 0, nil, &dataSize) == noErr else {
        return false
    }
    let count = Int(dataSize) / MemoryLayout<AudioDeviceID>.size
    var deviceIds = [AudioDeviceID](repeating: 0, count: count)
    guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &propAddress, 0, nil, &dataSize, &deviceIds) == noErr else {
        return false
    }
    for devId in deviceIds {
        var streamAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyStreams,
            mScope: kAudioDevicePropertyScopeInput,
            mElement: kAudioObjectPropertyElementMain
        )
        var streamSize: UInt32 = 0
        if AudioObjectGetPropertyDataSize(devId, &streamAddr, 0, nil, &streamSize) != noErr || streamSize == 0 {
            continue
        }
        var running: UInt32 = 0
        var runSize = UInt32(MemoryLayout<UInt32>.size)
        var runAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        if AudioObjectGetPropertyData(devId, &runAddr, 0, nil, &runSize, &running) == noErr && running != 0 {
            return true
        }
    }
    return false
}

// MARK: - Meeting Detection (#32)

private func runDetectMeeting() {
    let micActive = isAnyMicRunning()
    let knownMeetingApps: [(bundlePrefix: String, display: String)] = [
        ("us.zoom.xos", "Zoom"),
        ("com.microsoft.teams", "Microsoft Teams"),
        ("com.tinyspeck.slackmacgap", "Slack"),
        ("com.apple.FaceTime", "FaceTime"),
        ("com.cisco.webexmeetingsapp", "Webex"),
        ("com.hnc.Discord", "Discord"),
        ("com.google.Chrome", "Google Meet / Browser"),
        ("company.thebrowser.Browser", "Google Meet / Browser"),
        ("com.apple.Safari", "Google Meet / Browser"),
    ]
    let running = NSWorkspace.shared.runningApplications
    var matchedApp: String? = nil
    for app in running {
        guard let bid = app.bundleIdentifier else { continue }
        if let hit = knownMeetingApps.first(where: { bid.hasPrefix($0.bundlePrefix) }) {
            // Browsers only count as an active meeting when a microphone is actually running.
            if hit.display.contains("Browser") && !micActive { continue }
            matchedApp = hit.display
            break
        }
    }
    printJson([
        "active": micActive && matchedApp != nil,
        "micActive": micActive,
        "app": matchedApp ?? "",
    ])
}

// MARK: - EventKit Calendar (#32)

private func runCalendar(_ args: [String]) {
    var aroundMs = Int64(Date().timeIntervalSince1970 * 1000)
    if let idx = args.firstIndex(of: "--around-ms"), idx + 1 < args.count, let parsed = Int64(args[idx + 1]) {
        aroundMs = parsed
    }
    let store = EKEventStore()
    let status = calendarStatusString()
    if status != "authorized" {
        printJson(["status": status, "found": false])
        return
    }
    let center = Date(timeIntervalSince1970: Double(aroundMs) / 1000.0)
    let start = center.addingTimeInterval(-30 * 60)
    let end = center.addingTimeInterval(30 * 60)
    let predicate = store.predicateForEvents(withStart: start, end: end, calendars: nil)
    let events = store.events(matching: predicate)
        .filter { !$0.isAllDay }
        .sorted { abs($0.startDate.timeIntervalSince(center)) < abs($1.startDate.timeIntervalSince(center)) }
    guard let best = events.first else {
        printJson(["status": "authorized", "found": false])
        return
    }
    let attendees = (best.attendees ?? []).compactMap { $0.name }.filter { !$0.isEmpty }
    printJson([
        "status": "authorized",
        "found": true,
        "title": best.title ?? "",
        "startMs": Int64(best.startDate.timeIntervalSince1970 * 1000),
        "endMs": Int64(best.endDate.timeIntervalSince1970 * 1000),
        "attendees": attendees,
    ])
}

// MARK: - macOS Keychain SecureStore (#30 / S15)

private func runKeychain(_ args: [String]) -> Int32 {
    guard let op = args.first else { return 2 }
    switch op {
    case "get":
        guard args.count >= 2 else { return 2 }
        let key = args[1]
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound {
            return 3
        }
        guard status == errSecSuccess, let data = result as? Data else {
            return 1
        }
        FileHandle.standardOutput.write(data)
        return 0

    case "contains":
        guard args.count >= 2 else { return 2 }
        let key = args[1]
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: key,
            kSecReturnAttributes as String: false,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        let status = SecItemCopyMatching(query as CFDictionary, nil)
        return status == errSecSuccess ? 0 : 3

    case "set":
        guard args.count >= 2 else { return 2 }
        let key = args[1]
        let data = FileHandle.standardInput.readDataToEndOfFile()
        let baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: key,
        ]
        SecItemDelete(baseQuery as CFDictionary)
        var addQuery = baseQuery
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(addQuery as CFDictionary, nil)
        return status == errSecSuccess ? 0 : 1

    case "delete":
        guard args.count >= 2 else { return 2 }
        let key = args[1]
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: key,
        ]
        let status = SecItemDelete(query as CFDictionary)
        return (status == errSecSuccess || status == errSecItemNotFound) ? 0 : 1

    case "remove-prefix":
        guard args.count >= 2 else { return 2 }
        let prefix = args[1]
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecReturnAttributes as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return 0 }
        guard status == errSecSuccess, let items = result as? [[String: Any]] else { return 1 }
        for item in items {
            if let account = item[kSecAttrAccount as String] as? String, account.hasPrefix(prefix) {
                let delQuery: [String: Any] = [
                    kSecClass as String: kSecClassGenericPassword,
                    kSecAttrService as String: keychainService,
                    kSecAttrAccount as String: account,
                ]
                SecItemDelete(delQuery as CFDictionary)
            }
        }
        return 0

    default:
        return 2
    }
}

// MARK: - Dual-Channel ScreenCaptureKit + Mic Capture (#30)

private final class PcmRingBuffer {
    private let lock = NSLock()
    private var samples: [Int16] = []

    func append(_ newSamples: [Int16]) {
        lock.lock()
        samples.append(contentsOf: newSamples)
        // Cap at 4 seconds of 16 kHz audio to avoid unbounded drift.
        if samples.count > 64_000 {
            samples.removeFirst(samples.count - 64_000)
        }
        lock.unlock()
    }

    func drain(count: Int) -> [Int16] {
        lock.lock()
        defer { lock.unlock() }
        if samples.count >= count {
            let slice = Array(samples.prefix(count))
            samples.removeFirst(count)
            return slice
        }
        var out = samples
        samples.removeAll(keepingCapacity: true)
        if out.count < count {
            out.append(contentsOf: repeatElement(Int16(0), count: count - out.count))
        }
        return out
    }
}

private func wavHeader(dataBytes: UInt32, sampleRate: UInt32, channels: UInt16) -> Data {
    var d = Data(capacity: 44)
    func putU32(_ v: UInt32) { var le = v.littleEndian; withUnsafeBytes(of: &le) { d.append(contentsOf: $0) } }
    func putU16(_ v: UInt16) { var le = v.littleEndian; withUnsafeBytes(of: &le) { d.append(contentsOf: $0) } }
    d.append(contentsOf: "RIFF".utf8)
    putU32(36 &+ dataBytes)
    d.append(contentsOf: "WAVE".utf8)
    d.append(contentsOf: "fmt ".utf8)
    putU32(16)
    putU16(1) // PCM
    putU16(channels)
    putU32(sampleRate)
    let blockAlign = channels * 2
    putU32(sampleRate * UInt32(blockAlign))
    putU16(blockAlign)
    putU16(16)
    d.append(contentsOf: "data".utf8)
    putU32(dataBytes)
    return d
}

@available(macOS 13.0, *)
private final class SystemAudioStreamOutput: NSObject, SCStreamOutput {
    let ring: PcmRingBuffer
    init(ring: PcmRingBuffer) { self.ring = ring }

    func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .audio, sampleBuffer.isValid else { return }
        guard let desc = CMSampleBufferGetFormatDescription(sampleBuffer),
              let asbdPtr = CMAudioFormatDescriptionGetStreamBasicDescription(desc) else { return }
        let asbd = asbdPtr.pointee
        var blockBuffer: CMBlockBuffer?
        var audioBufferList = AudioBufferList()
        var listSize = MemoryLayout<AudioBufferList>.size
        let status = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: &listSize,
            bufferListOut: &audioBufferList,
            bufferListSize: listSize,
            blockBufferAllocator: nil,
            blockBufferMemoryAllocator: nil,
            flags: 0,
            blockBufferOut: &blockBuffer
        )
        guard status == noErr, let dataPtr = audioBufferList.mBuffers.mData else { return }
        let byteCount = Int(audioBufferList.mBuffers.mDataByteSize)
        if (asbd.mFormatFlags & kAudioFormatFlagIsFloat) != 0 && asbd.mBitsPerChannel == 32 {
            let floatCount = byteCount / MemoryLayout<Float>.size
            let floats = dataPtr.bindMemory(to: Float.self, capacity: floatCount)
            var out = [Int16](repeating: 0, count: floatCount)
            for i in 0..<floatCount {
                let clamped = max(-1.0, min(1.0, floats[i]))
                out[i] = Int16(clamped * 32767.0)
            }
            ring.append(out)
        } else if asbd.mBitsPerChannel == 16 {
            let sampleCount = byteCount / MemoryLayout<Int16>.size
            let int16s = dataPtr.bindMemory(to: Int16.self, capacity: sampleCount)
            ring.append(Array(UnsafeBufferPointer(start: int16s, count: sampleCount)))
        }
    }
}

private func runCapture(_ args: [String]) -> Int32 {
    guard let outIdx = args.firstIndex(of: "--output"), outIdx + 1 < args.count else {
        printJson(["event": "error", "message": "Missing --output <wavPath>"])
        return 2
    }
    let outputPath = args[outIdx + 1]
    let micOnly = args.contains("--mic-only")
    let systemOnly = args.contains("--system-only")
    let dualChannel = !micOnly && !systemOnly
    let channels: UInt16 = dualChannel ? 2 : 1
    let sampleRate: Double = 16_000.0

    // Create output WAV with owner-only 0600 permissions and O_NOFOLLOW to prevent symlink clobbering.
    let fd = open(outputPath, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW, S_IRUSR | S_IWUSR)
    guard fd >= 0 else {
        printJson(["event": "error", "message": "Cannot open output WAV for writing"])
        return 1
    }
    let handle = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
    handle.write(wavHeader(dataBytes: 0, sampleRate: 16_000, channels: channels))
    handle.seekToEndOfFile()

    let micRing = PcmRingBuffer()
    let sysRing = PcmRingBuffer()
    var paused = false
    var running = true
    let stateLock = NSLock()

    // 1. Start Microphone capture via AVAudioEngine
    let engine = AVAudioEngine()
    if !systemOnly {
        let inputNode = engine.inputNode
        let hwFormat = inputNode.outputFormat(forBus: 0)
        if let targetFormat = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: sampleRate, channels: 1, interleaved: true),
           let converter = AVAudioConverter(from: hwFormat, to: targetFormat) {
            inputNode.installTap(onBus: 0, bufferSize: 1600, format: hwFormat) { buffer, _ in
                let ratio = sampleRate / hwFormat.sampleRate
                let outFrames = AVAudioFrameCount(Double(buffer.frameLength) * ratio) + 64
                guard let converted = AVAudioPCMBuffer(pcmFormat: targetFormat, frameCapacity: outFrames) else { return }
                var error: NSError?
                var supplied = false
                converter.convert(to: converted, error: &error) { _, outStatus in
                    if supplied {
                        outStatus.pointee = .noDataNow
                        return nil
                    }
                    supplied = true
                    outStatus.pointee = .haveData
                    return buffer
                }
                if error == nil, let ch = converted.int16ChannelData?[0] {
                    let count = Int(converted.frameLength)
                    micRing.append(Array(UnsafeBufferPointer(start: ch, count: count)))
                }
            }
            do {
                try engine.start()
            } catch {
                printJson(["event": "error", "permissionRequired": micStatusString() != "authorized", "message": "Microphone start failed: \(error.localizedDescription)"])
                try? handle.close()
                return 1
            }
        }
    }

    // 2. Start System/Screen audio capture via ScreenCaptureKit (macOS 13+)
    var scStream: AnyObject? = nil
    var scOutput: AnyObject? = nil
    if !micOnly {
        if #available(macOS 13.0, *) {
            if !CGPreflightScreenCaptureAccess() {
                printJson(["event": "error", "permissionRequired": true, "permission": "screenAudio", "message": "Screen & System Audio Recording permission is required in System Settings -> Privacy & Security."])
                engine.stop()
                try? handle.close()
                return 4
            }
            let sem = DispatchSemaphore(value: 0)
            var startErr: Error? = nil
            Task {
                do {
                    let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: false)
                    guard let display = content.displays.first else {
                        throw NSError(domain: "Velum", code: 1, userInfo: [NSLocalizedDescriptionKey: "No active display for ScreenCaptureKit audio"])
                    }
                    let filter = SCContentFilter(display: display, excludingWindows: [])
                    let config = SCStreamConfiguration()
                    config.capturesAudio = true
                    config.excludesCurrentProcessAudio = true
                    config.sampleRate = 16_000
                    config.channelCount = 1
                    config.width = 2
                    config.height = 2
                    config.minimumFrameInterval = CMTime(value: 1, timescale: 1)
                    let stream = SCStream(filter: filter, configuration: config, delegate: nil)
                    let output = SystemAudioStreamOutput(ring: sysRing)
                    let queue = DispatchQueue(label: "dev.velum.system-audio")
                    try stream.addStreamOutput(output, type: .audio, sampleHandlerQueue: queue)
                    try await stream.startCapture()
                    scStream = stream
                    scOutput = output
                } catch {
                    startErr = error
                }
                sem.signal()
            }
            _ = sem.wait(timeout: .now() + 10)
            if let err = startErr {
                printJson(["event": "error", "permissionRequired": true, "message": "ScreenCaptureKit audio failed: \(err.localizedDescription)"])
                engine.stop()
                try? handle.close()
                return 4
            }
        }
    }

    printJson(["event": "started", "channels": Int(channels), "sampleRate": 16_000])

    // 3. Stdin command listener (pause / resume / stop)
    DispatchQueue.global(qos: .userInitiated).async {
        while let line = readLine() {
            let cmd = line.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            stateLock.lock()
            switch cmd {
            case "pause": paused = true
            case "resume": paused = false
            case "stop": running = false
            default: break
            }
            stateLock.unlock()
            if cmd == "stop" { break }
        }
        stateLock.lock()
        running = false
        stateLock.unlock()
    }

    // 4. Synchronized 20 ms (320 frames @ 16 kHz) writer loop
    var totalDataBytes: UInt32 = 0
    let framesPerTick = 320
    var lastCheckpointBytes: UInt32 = 0
    while true {
        stateLock.lock()
        let isRunning = running
        let isPaused = paused
        stateLock.unlock()
        if !isRunning { break }
        Thread.sleep(forTimeInterval: 0.02)
        if isPaused {
            _ = micRing.drain(count: framesPerTick)
            _ = sysRing.drain(count: framesPerTick)
            continue
        }
        let chunkData: Data
        if dualChannel {
            let mic = micRing.drain(count: framesPerTick)
            let sys = sysRing.drain(count: framesPerTick)
            var interleaved = [Int16](repeating: 0, count: framesPerTick * 2)
            for i in 0..<framesPerTick {
                interleaved[i * 2] = mic[i]     // Channel 0 (Left) = Mic (You)
                interleaved[i * 2 + 1] = sys[i] // Channel 1 (Right) = System Audio (Remote)
            }
            chunkData = interleaved.withUnsafeBufferPointer { Data(buffer: $0) }
        } else if micOnly {
            let mic = micRing.drain(count: framesPerTick)
            chunkData = mic.withUnsafeBufferPointer { Data(buffer: $0) }
        } else {
            let sys = sysRing.drain(count: framesPerTick)
            chunkData = sys.withUnsafeBufferPointer { Data(buffer: $0) }
        }
        handle.write(chunkData)
        totalDataBytes &+= UInt32(chunkData.count)
        if totalDataBytes &- lastCheckpointBytes >= 64_000 {
            let pos = handle.offsetInFile
            handle.seek(toFileOffset: 0)
            handle.write(wavHeader(dataBytes: totalDataBytes, sampleRate: 16_000, channels: channels))
            handle.seek(toFileOffset: pos)
            try? handle.synchronize()
            lastCheckpointBytes = totalDataBytes
        }
    }

    // 5. Clean shutdown & finalize WAV header
    engine.stop()
    if !systemOnly { engine.inputNode.removeTap(onBus: 0) }
    if #available(macOS 13.0, *), let stream = scStream as? SCStream {
        let stopSem = DispatchSemaphore(value: 0)
        Task {
            try? await stream.stopCapture()
            stopSem.signal()
        }
        _ = stopSem.wait(timeout: .now() + 3)
    }
    _ = scOutput
    handle.seek(toFileOffset: 0)
    handle.write(wavHeader(dataBytes: totalDataBytes, sampleRate: 16_000, channels: channels))
    try? handle.synchronize()
    try? handle.close()
    printJson(["event": "stopped", "dataBytes": Int(totalDataBytes), "channels": Int(channels)])
    return 0
}

// MARK: - Main Entry

let args = Array(CommandLine.arguments.dropFirst())
guard let command = args.first else {
    fputs("Usage: velum-macos-helper <permissions|audio-devices|capture|keychain|calendar|detect-meeting>\n", stderr)
    exit(2)
}
let rest = Array(args.dropFirst())
switch command {
case "permissions":
    runPermissions(rest)
    exit(0)
case "audio-devices":
    printJsonArray(listInputAudioDevices())
    exit(0)
case "detect-meeting":
    runDetectMeeting()
    exit(0)
case "calendar":
    runCalendar(rest)
    exit(0)
case "keychain":
    exit(runKeychain(rest))
case "capture":
    exit(runCapture(rest))
default:
    fputs("Unknown command: \(command)\n", stderr)
    exit(2)
}
