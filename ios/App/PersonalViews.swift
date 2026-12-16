import SwiftUI

/// Set up medication reminders and see what became of them. Off until turned on.
struct MedicationView: View {
    @ObservedObject var medication: MedicationService
    @State private var editing: Medicine?
    @State private var asksToDelete = false

    var body: some View {
        ThemedList {
            Section {
                Toggle("Medication Reminders", isOn: Binding(get: { medication.isOn }, set: { medication.setOn($0) }))
            } footer: {
                Text("Off until you turn it on. Names, doses and times stay on this iPhone and your watch, and aren't saved to Health. The watch reminds you at each time, also without the iPhone. Not Wearable doesn't give medical advice.")
            }

            if medication.isOn {
                Section("Medicines") {
                    ForEach(medication.data.medicines) { medicine in
                        Button { editing = medicine } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(medicine.name.isEmpty ? "Unnamed" : medicine.name).foregroundStyle(Color.primary)
                                Text(summary(medicine)).font(.footnote).foregroundStyle(.secondary)
                            }
                        }
                    }
                    .onDelete { offsets in
                        for index in offsets { medication.remove(medication.data.medicines[index].id) }
                    }
                    Button("Add Medicine") { editing = Medicine() }
                }

                Section {
                    Toggle("Names in Reminders", isOn: Binding(
                        get: { medication.data.showsNames }, set: { medication.setShowsNames($0) }
                    ))
                } footer: {
                    Text("Off, a reminder on the watch only says “Medication reminder”. On, it also says the name and dose, which anyone who sees the screen can read.")
                }

                Section("History") {
                    if medication.data.history.isEmpty {
                        Text("Nothing yet. Doses you take, skip or miss are listed here.").foregroundStyle(.secondary)
                    }
                    ForEach(medication.data.history.prefix(100)) { record in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(record.name)
                                Text(record.date.formatted(date: .abbreviated, time: .shortened))
                                    .font(.footnote).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Text(record.status.title).foregroundStyle(color(record.status))
                        }
                    }
                    if !medication.data.history.isEmpty {
                        Button("Delete History…", role: .destructive) { asksToDelete = true }
                    }
                }
            }
        }
        .navigationTitle("Medication")
        .sheet(item: $editing) { medicine in
            MedicineEditor(medicine: medicine) { medication.save($0) }
        }
        .confirmationDialog("Delete the medication history?", isPresented: $asksToDelete, titleVisibility: .visible) {
            Button("Delete History", role: .destructive) { medication.deleteHistory() }
        } message: {
            Text("This can't be undone. Your medicines and times stay.")
        }
    }

    private func summary(_ medicine: Medicine) -> String {
        let times = medicine.times.sorted().map { Self.time($0).formatted(date: .omitted, time: .shortened) }
        return ([medicine.dose].filter { !$0.isEmpty } + [times.joined(separator: ", ")]).joined(separator: " · ")
    }

    private func color(_ status: DoseStatus) -> Color {
        switch status {
        case .taken: .green
        case .skipped: .secondary
        case .missed: .orange
        }
    }

    static func time(_ minutes: Int) -> Date {
        Calendar.current.date(bySettingHour: minutes / 60, minute: minutes % 60, second: 0, of: .now) ?? .now
    }
}

private struct MedicineEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State var medicine: Medicine
    let onSave: (Medicine) -> Void

    var body: some View {
        NavigationStack {
            ThemedForm {
                Section {
                    TextField("Name", text: $medicine.name)
                    TextField("Dose, such as 1 tablet", text: $medicine.dose)
                } footer: {
                    Text("Type what your doctor or the label says. Not Wearable doesn't suggest doses or check medicines against each other.")
                }
                Section("Every Day At") {
                    ForEach(medicine.times.indices, id: \.self) { index in
                        DatePicker("Time", selection: time(index), displayedComponents: .hourAndMinute)
                    }
                    .onDelete { medicine.times.remove(atOffsets: $0) }
                    if medicine.times.count < 12 {
                        Button("Add Time") { medicine.times.append(12 * 60) }
                    }
                }
            }
            .navigationTitle(medicine.name.isEmpty ? "New Medicine" : medicine.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        onSave(medicine)
                        dismiss()
                    }
                    .disabled(medicine.name.trimmingCharacters(in: .whitespaces).isEmpty || medicine.times.isEmpty)
                }
            }
        }
    }

    private func time(_ index: Int) -> Binding<Date> {
        Binding(
            get: { MedicationView.time(medicine.times[index]) },
            set: { date in
                let parts = Calendar.current.dateComponents([.hour, .minute], from: date)
                medicine.times[index] = (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
            }
        )
    }
}

/// Log the period, flow and symptoms; see the day of the cycle and an estimate of the next period. Off until turned on.
struct CycleView: View {
    @ObservedObject var cycle: CycleService
    @State private var logDate = Date.now
    @State private var asksToDelete = false

    private var day: Day { Day(logDate) }
    private var today: Day { Day(.now) }
    private var entries: [CycleEntry] { cycle.data.entries }

    var body: some View {
        ThemedList {
            Section {
                Toggle("Cycle Tracking", isOn: Binding(get: { cycle.isOn }, set: { cycle.setOn($0) }))
            } footer: {
                Text("Off until you turn it on. What you log stays on this iPhone and your watch. You can log on either.")
            }

            if cycle.isOn {
                Section {
                    LabeledContent("Today") {
                        Text(CycleMath.dayOfCycle(entries, today: today).map { "Day \($0)" } ?? "No recent period")
                    }
                    if let estimate = CycleMath.estimate(entries, today: today) {
                        LabeledContent("Next Period, Estimated") {
                            Text("About \(estimate.nextStart.date.formatted(date: .abbreviated, time: .omitted))")
                        }
                    }
                } footer: {
                    Text(estimateNote)
                }

                Section("Log") {
                    DatePicker("Day", selection: $logDate, in: ...Date.now, displayedComponents: .date)
                    Button("Period Started") { cycle.log(.start, on: day) }
                    Button("Period Ended") { cycle.log(.end, on: day) }
                    Picker("Flow", selection: Binding(
                        get: { CycleMath.flow(entries, on: day) },
                        set: { if let flow = $0 { cycle.log(.flow, flow.rawValue, on: day) } }
                    )) {
                        Text("None").tag(CycleFlow?.none)
                        ForEach(CycleFlow.allCases) { Text($0.title).tag(CycleFlow?.some($0)) }
                    }
                }

                Section("Symptoms") {
                    let logged = CycleMath.symptoms(entries, on: day)
                    ForEach(CycleSymptom.allCases) { symptom in
                        Button { toggle(symptom, isLogged: logged.contains(symptom)) } label: {
                            HStack {
                                Text(symptom.title).foregroundStyle(Color.primary)
                                Spacer()
                                if logged.contains(symptom) { Image(systemName: "checkmark") }
                            }
                        }
                    }
                }

                if CycleHealthWriter.isAvailable {
                    Section {
                        Toggle("Save Flow to Health", isOn: Binding(
                            get: { cycle.data.savesToHealth },
                            set: { on in Task { await cycle.setSavesToHealth(on) } }
                        ))
                    } footer: {
                        Text(cycle.healthDenied
                            ? "Allow Not Wearable to save Menstrual Flow in Health › your picture › Apps."
                            : "Saves each day's flow, and the first day of each period, to Apple Health. Symptoms stay in Not Wearable.")
                    }
                }

                Section("Periods") {
                    let periods = CycleMath.periods(entries)
                    if periods.isEmpty {
                        Text("Nothing yet. Tap Period Started on the first day.").foregroundStyle(.secondary)
                    }
                    ForEach(periods.prefix(24), id: \.start) { period in
                        LabeledContent(period.start.date.formatted(date: .abbreviated, time: .omitted)) {
                            Text(period.end.map { "to \($0.date.formatted(date: .abbreviated, time: .omitted))" } ?? "")
                        }
                    }
                    if !entries.isEmpty {
                        Button("Delete History…", role: .destructive) { asksToDelete = true }
                    }
                }
            }
        }
        .navigationTitle("Cycle Tracking")
        .confirmationDialog("Delete the cycle history?", isPresented: $asksToDelete, titleVisibility: .visible) {
            Button("Delete History", role: .destructive) { cycle.deleteHistory() }
        } message: {
            Text("This deletes it from this iPhone and your watch, and can't be undone. Flow already saved to Health stays there: delete it in the Health app.")
        }
    }

    private var estimateNote: String {
        let needed = CycleMath.cyclesNeeded
        let base = "Only an estimate, from your own past cycles. Not for contraception or diagnosis."
        return CycleMath.estimate(entries, today: today) == nil ? "An estimate shows after \(needed) past cycles. " + base : base
    }

    private func toggle(_ symptom: CycleSymptom, isLogged: Bool) {
        if isLogged {
            for entry in entries where entry.kind == .symptom && entry.day == day && entry.value == symptom.rawValue {
                cycle.remove(entry.id)
            }
        } else {
            cycle.log(.symptom, symptom.rawValue, on: day)
        }
    }
}
