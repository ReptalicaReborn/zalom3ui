#if DEBUG && targetEnvironment(simulator) && arch(x86_64)
import Darwin
import Foundation

/// TEMPORARY: writes down what every thread is doing when the main thread doesn't answer for two seconds.
enum Watchdog {
    /// Must be called on the main thread.
    static func start(writingTo file: URL) {
        let main = mach_thread_self()
        if !FileManager.default.fileExists(atPath: file.path) { FileManager.default.createFile(atPath: file.path, contents: nil) }
        guard let output = try? FileHandle(forWritingTo: file) else { return }
        _ = try? output.seekToEnd()
        let write: (String) -> Void = { try? output.write(contentsOf: Data(($0 + "\n").utf8)) }
        let clock = DateFormatter()
        clock.dateFormat = "HH:mm:ss.SSS"
        clock.timeZone = TimeZone(identifier: "UTC")
        write("#### \(clock.string(from: Date())) started, process \(getpid())")
        let thread = Thread {
            while true {
                let answer = DispatchSemaphore(value: 0), asked = Date()
                DispatchQueue.main.async { answer.signal() }
                if answer.wait(timeout: .now() + 2) == .success {
                    Thread.sleep(forTimeInterval: 0.5)
                    continue
                }
                write("==== \(clock.string(from: asked)) no answer for 2 s")
                var looks = 0
                repeat {
                    looks += 1
                    write("---- look \(looks) at \(clock.string(from: Date()))")
                    // All threads now and then, the main thread often.
                    write(looks % 5 == 1 ? all(main) : describe(main, isMain: true))
                } while answer.wait(timeout: .now() + (looks < 10 ? 1.5 : 10)) == .timedOut && looks < 60
                write("==== \(clock.string(from: Date())) answered after \(String(format: "%.1f", Date().timeIntervalSince(asked))) s")
            }
        }
        thread.name = "watchdog"
        thread.qualityOfService = .userInteractive
        thread.start()
    }

    private static func all(_ main: thread_act_t) -> String {
        var list: thread_act_array_t?, count: mach_msg_type_number_t = 0
        guard task_threads(mach_task_self_, &list, &count) == KERN_SUCCESS, let list else { return "no threads" }
        let me = mach_thread_self()
        var text = describe(main, isMain: true)
        for index in 0..<Int(count) where list[index] != main && list[index] != me {
            text += "\n" + describe(list[index], isMain: false)
        }
        vm_deallocate(mach_task_self_, vm_address_t(UInt(bitPattern: list)), vm_size_t(Int(count) * MemoryLayout<thread_act_t>.size))
        return text
    }

    private static let room = 160
    /// Made before a thread is stopped: it could hold the lock that is needed to get memory.
    private static let found = UnsafeMutablePointer<UInt>.allocate(capacity: room)
    private static let pair = UnsafeMutablePointer<UInt>.allocate(capacity: 2)
    private static let state = UnsafeMutablePointer<x86_thread_state64_t>.allocate(capacity: 1)

    private static func describe(_ thread: thread_act_t, isMain: Bool) -> String {
        var info = thread_basic_info(), size = mach_msg_type_number_t(MemoryLayout<thread_basic_info>.size / MemoryLayout<natural_t>.size)
        _ = withUnsafeMutablePointer(to: &info) { pointer in
            pointer.withMemoryRebound(to: integer_t.self, capacity: Int(size)) {
                thread_info(thread, thread_flavor_t(THREAD_BASIC_INFO), $0, &size)
            }
        }
        var name = [CChar](repeating: 0, count: 128)
        if let id = pthread_from_mach_thread_np(thread) { pthread_getname_np(id, &name, name.count) }
        let used = Double(info.user_time.seconds + info.system_time.seconds)
            + Double(info.user_time.microseconds + info.system_time.microseconds) / 1_000_000
        let title = isMain ? "MAIN" : "thread \(thread) \(String(cString: name))"
        let count = walk(thread)
        var lines = ["\(title): \(info.run_state == TH_STATE_RUNNING ? "running" : "waiting"), used \(String(format: "%.2f", used)) s"]
        for index in 0..<count {
            var place = Dl_info()
            let address = found[index]
            if let pointer = UnsafeRawPointer(bitPattern: address), dladdr(pointer, &place) != 0 {
                let file = place.dli_fname.map { String(cString: $0).split(separator: "/").last.map(String.init) ?? "" } ?? "?"
                let symbol = place.dli_sname.map { String(cString: $0) } ?? "?"
                lines.append("  \(file)  \(symbol) + \(address - UInt(bitPattern: place.dli_saddr))")
            } else {
                lines.append("  ? \(String(address, radix: 16))")
            }
        }
        return lines.joined(separator: "\n")
    }

    /// Fills `found` with the addresses on a thread's stack. Gets no memory while the thread is stopped.
    private static func walk(_ thread: thread_act_t) -> Int {
        var size = mach_msg_type_number_t(MemoryLayout<x86_thread_state64_t>.size / MemoryLayout<natural_t>.size)
        let raw = UnsafeMutableRawPointer(state).assumingMemoryBound(to: natural_t.self)
        let target = vm_address_t(UInt(bitPattern: pair)), found = found, state = state
        guard thread_suspend(thread) == KERN_SUCCESS else { return 0 }
        var count = 0
        if thread_get_state(thread, thread_state_flavor_t(x86_THREAD_STATE64), raw, &size) == KERN_SUCCESS {
            found[0] = UInt(state.pointee.__rip)
            count = 1
            var frame = UInt(state.pointee.__rbp), copied: vm_size_t = 0
            // A system call hasn't got a frame of its own: its caller is on top of the stack.
            if vm_read_overwrite(mach_task_self_, vm_address_t(state.pointee.__rsp), 8, target, &copied) == KERN_SUCCESS {
                found[1] = pair[0]
                count = 2
            }
            while count < room, frame != 0,
                  vm_read_overwrite(mach_task_self_, vm_address_t(frame), 16, target, &copied) == KERN_SUCCESS, pair[1] != 0 {
                found[count] = pair[1]
                count += 1
                guard pair[0] > frame else { break }
                frame = pair[0]
            }
        }
        thread_resume(thread)
        return count
    }
}
#endif
