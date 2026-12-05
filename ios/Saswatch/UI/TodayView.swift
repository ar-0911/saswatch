import SwiftUI

/// "Today" from the approved design: recovery dial, then HR / steps / sleep / stress
/// cards, then fitness and body. Each card opens its detail screen.
struct TodayView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let i = model.insights
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                header
                recoveryCard(i)
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                    NavigationLink { HeartRateView() } label: { hrCard(i) }
                    stepsCard(i)
                    NavigationLink { SleepStressView() } label: { sleepCard(i) }
                    NavigationLink { SleepStressView() } label: { stressCard(i) }
                    NavigationLink { FitnessView() } label: { fitnessCard(i) }
                    NavigationLink { BodyView() } label: { bodyCard(i) }
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 24)
        }
        .background(GridBackground())
        .refreshable { await model.syncAll() }
        .toolbar(.hidden, for: .navigationBar)
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                HudLabel(Date.now.formatted(.dateTime.weekday(.abbreviated).day(.twoDigits).month(.twoDigits).year()), size: 10)
                Spacer()
                Pill(text: model.link.state == .off ? "BT OFF" : "LINK · BT · E2E",
                     on: model.link.state == .ready || model.link.state == .syncing)
            }
            Text("Today").font(Hud.sans(30, .semibold)).foregroundStyle(Hud.text)
        }
        .padding(.top, 12)
    }

    private func recoveryCard(_ i: Insights) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                HudLabel("00 · Recovery")
                Spacer()
                if let d = i.recoveryDelta {
                    HudLabel("\(d >= 0 ? "↑" : "↓")\(abs(d)) vs 7d avg", color: Hud.orangeText)
                }
            }
            HStack(spacing: 18) {
                ZStack {
                    SegmentRing(fraction: Double(i.recovery?.score ?? 0) / 100)
                    VStack(spacing: 2) {
                        Numeral(value: i.recovery.map { "\($0.score)" } ?? "--", size: 44, glow: true)
                        HudLabel(i.recovery?.label ?? "Needs a night", color: Hud.orangeText, size: 9)
                    }
                }
                .frame(width: 150, height: 150)
                VStack(alignment: .leading, spacing: 12) {
                    StatCell(label: "Sleep", value: i.sleep.map { Fmt.hm($0.asleep) } ?? "--")
                    StatCell(label: "RHR", value: Fmt.int(i.restHR))
                    StatCell(label: "Stress", value: i.stressToday.last.map { Analytics.stressLabel($0.v) } ?? "--", accent: true)
                }
            }
            .frame(maxWidth: .infinity)
        }
        .hudPanel()
    }

    private func card<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            content()
        }
        .frame(minHeight: 118, alignment: .topLeading)
        .hudPanel(padding: 12)
    }

    private func hrCard(_ i: Insights) -> some View {
        card("hr") {
            HStack { HudLabel("01 · HR", size: 9); Spacer(); if isLive(i) { HudLabel("● Live", color: Hud.orangeText, size: 9) } }
            Numeral(value: i.hrLatest.map { Fmt.int($0.v) } ?? "--", unit: "bpm", size: 26)
            Sparkline(points: i.hrToday).frame(height: 34)
        }
    }

    private func stepsCard(_ i: Insights) -> some View {
        let goal = Double(model.profile.stepGoal)
        return card("steps") {
            HudLabel("02 · Steps", size: 9)
            Numeral(value: i.steps.formatted(.number.precision(.fractionLength(0))), size: 26)
            GlowBar(fraction: i.steps / goal)
            HudLabel("\(Int(i.steps / goal * 100))% / \(Int(goal / 1000))K", size: 9)
        }
    }

    private func sleepCard(_ i: Insights) -> some View {
        card("sleep") {
            HudLabel("03 · Sleep", size: 9)
            Numeral(value: i.sleep.map { Fmt.hm($0.asleep) } ?? "--", size: 26)
            if let s = i.sleep {
                Hypnogram(epochs: s.epochs).frame(height: 30)
                HudLabel("\(Fmt.clock(s.window.start)) → \(Fmt.clock(s.window.end))", size: 9)
            } else {
                EmptyHint(text: "Wear the watch to bed")
            }
        }
    }

    private func stressCard(_ i: Insights) -> some View {
        let peak = i.stressToday.max { $0.v < $1.v }
        return card("stress") {
            HudLabel("04 · Stress", size: 9)
            Numeral(value: i.stressToday.last.map { Fmt.int($0.v) } ?? "--", unit: "/100", size: 26)
            Sparkline(points: i.stressToday).frame(height: 30)
            if let peak { HudLabel("Peak \(Fmt.int(peak.v)) @ \(Fmt.clock(peak.t))", size: 9) }
        }
    }

    private func fitnessCard(_ i: Insights) -> some View {
        card("fitness") {
            HudLabel("05 · Fitness", size: 9)
            Numeral(value: i.vo2.map { Fmt.int($0.value) } ?? "--", unit: "VO2", size: 26)
            HudLabel("Load · \(i.load.label)", color: Hud.orangeText, size: 9)
        }
    }

    private func bodyCard(_ i: Insights) -> some View {
        card("body") {
            HudLabel("06 · Body", size: 9)
            Numeral(value: Fmt.int(i.nightRMSSD), unit: "ms HRV", size: 26)
            HudLabel("Skin \(i.skinDelta.map { ($0 >= 0 ? "+" : "") + Fmt.one($0) + "°" } ?? "--")", size: 9)
        }
    }

    private func isLive(_ i: Insights) -> Bool {
        guard let t = i.hrLatest?.t else { return false }
        return Date.now.timeIntervalSince(t) < 15 * 60
    }
}
