import SwiftUI
import UIKit

/// Design tokens from the approved mockup: black, glowing orange, mono numerals,
/// HUD corner brackets. Each colour has a dark and a light value, so light mode
/// follows the same style. Like a design-tokens file: screens never use raw colours.
enum Hud {
    static let bg = dyn(dark: 0x000000, light: 0xF6F5F2)
    static let panel = dyn(dark: 0x0A0A0C, light: 0xFFFFFF)
    static let line = dyn(dark: 0x1E1E22, light: 0xE4E2DD)
    static let line2 = dyn(dark: 0x26262A, light: 0xD6D3CC)
    static let track = dyn(dark: 0x1C1C20, light: 0xECEAE5)
    static let orange = Color(hex: 0xFF7A1A)
    static let orangeHi = dyn(dark: 0xFFB27A, light: 0xE0600A)
    static let orangeText = dyn(dark: 0xFFA866, light: 0xC2540A)
    static let orangeDeep = dyn(dark: 0x5A2A0C, light: 0xF5C9A6)
    static let orangeMid = Color(hex: 0xB8520E)
    static let text = dyn(dark: 0xF4F4F5, light: 0x141416)
    static let muted = dyn(dark: 0x8A8A93, light: 0x6B6B73)
    static let dim = dyn(dark: 0x5C5C66, light: 0x9A9AA2)

    static func mono(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        .system(size: size, weight: weight, design: .monospaced)
    }
    static func sans(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        .system(size: size, weight: weight, design: .default)
    }

    private static func dyn(dark: UInt32, light: UInt32) -> Color {
        Color(UIColor { $0.userInterfaceStyle == .light ? UIColor(hex: light) : UIColor(hex: dark) })
    }
}

extension Color {
    init(hex: UInt32, alpha: Double = 1) {
        self.init(.sRGB,
                  red: Double((hex >> 16) & 0xFF) / 255,
                  green: Double((hex >> 8) & 0xFF) / 255,
                  blue: Double(hex & 0xFF) / 255,
                  opacity: alpha)
    }
}

extension UIColor {
    convenience init(hex: UInt32) {
        self.init(red: CGFloat((hex >> 16) & 0xFF) / 255,
                  green: CGFloat((hex >> 8) & 0xFF) / 255,
                  blue: CGFloat(hex & 0xFF) / 255,
                  alpha: 1)
    }
}

/// Small mono caps label, e.g. "01 · HR".
struct HudLabel: View {
    let text: String
    var color: Color = Hud.muted
    var size: CGFloat = 10
    init(_ text: String, color: Color = Hud.muted, size: CGFloat = 10) {
        self.text = text; self.color = color; self.size = size
    }
    var body: some View {
        Text(text.uppercased())
            .font(Hud.mono(size))
            .tracking(size * 0.16)
            .foregroundStyle(color)
            .lineLimit(1)
    }
}

/// Big mono number with an optional small unit, e.g. "72 BPM".
struct Numeral: View {
    let value: String
    var unit: String? = nil
    var size: CGFloat = 34
    var glow = false
    var color: Color = Hud.text
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 3) {
            Text(value)
                .font(Hud.mono(size, .medium))
                .tracking(-size * 0.03)
                .foregroundStyle(color)
                .shadow(color: glow ? Hud.orange.opacity(0.35) : .clear, radius: 10)
            if let unit {
                Text(unit.uppercased()).font(Hud.mono(11)).tracking(1).foregroundStyle(Hud.muted)
            }
        }
    }
}

/// Panel with a thin border and orange corner brackets (top-left, bottom-right).
struct HudPanel: ViewModifier {
    var brackets = true
    var padding: CGFloat = 14
    func body(content: Content) -> some View {
        content
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Hud.panel.opacity(0.92), in: RoundedRectangle(cornerRadius: 4))
            .overlay(RoundedRectangle(cornerRadius: 4).stroke(Hud.line, lineWidth: 1))
            .overlay {
                if brackets { Brackets().stroke(Hud.orange.opacity(0.9), lineWidth: 1.5) }
            }
    }
}

struct Brackets: Shape {
    var len: CGFloat = 10
    func path(in r: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: r.minX, y: r.minY + len)); p.addLine(to: CGPoint(x: r.minX, y: r.minY)); p.addLine(to: CGPoint(x: r.minX + len, y: r.minY))
        p.move(to: CGPoint(x: r.maxX - len, y: r.maxY)); p.addLine(to: CGPoint(x: r.maxX, y: r.maxY)); p.addLine(to: CGPoint(x: r.maxX, y: r.maxY - len))
        return p
    }
}

extension View {
    func hudPanel(brackets: Bool = true, padding: CGFloat = 14) -> some View {
        modifier(HudPanel(brackets: brackets, padding: padding))
    }
}

/// The faint 20 pt grid behind every screen.
struct GridBackground: View {
    var body: some View {
        Canvas { ctx, size in
            var p = Path()
            stride(from: 0, through: size.width, by: 20).forEach { x in
                p.move(to: CGPoint(x: x, y: 0)); p.addLine(to: CGPoint(x: x, y: size.height))
            }
            stride(from: 0, through: size.height, by: 20).forEach { y in
                p.move(to: CGPoint(x: 0, y: y)); p.addLine(to: CGPoint(x: size.width, y: y))
            }
            ctx.stroke(p, with: .color(Hud.text.opacity(0.035)), lineWidth: 1)
        }
        .background(Hud.bg)
        .ignoresSafeArea()
    }
}

/// Screen shell: grid background, title row with an optional back button.
struct HudScreen<Content: View>: View {
    let title: String
    @ViewBuilder var content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) { content }
                .padding(.horizontal, 20)
                .padding(.bottom, 24)
        }
        .background(GridBackground())
        .navigationTitle("")
        .toolbar {
            ToolbarItem(placement: .principal) {
                Text(title.uppercased()).font(Hud.mono(12, .medium)).tracking(2.2).foregroundStyle(Hud.text)
            }
        }
        .toolbarBackground(Hud.bg, for: .navigationBar)
    }
}

enum Fmt {
    static func hm(_ seconds: TimeInterval) -> String {
        let m = Int(seconds / 60)
        return String(format: "%d:%02d", m / 60, m % 60)
    }
    static func clock(_ d: Date) -> String {
        d.formatted(.dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits))
    }
    static func int(_ v: Double?) -> String {
        guard let v else { return "--" }
        return v.formatted(.number.precision(.fractionLength(0)))
    }
    static func one(_ v: Double?) -> String {
        guard let v else { return "--" }
        return v.formatted(.number.precision(.fractionLength(1)))
    }
    static func ago(_ d: Date?, now: Date = .now) -> String {
        guard let d else { return "never" }
        let m = Int(now.timeIntervalSince(d) / 60)
        if m < 1 { return "just now" }
        if m < 60 { return "\(m) min ago" }
        if m < 60 * 24 { return "\(m / 60) h ago" }
        return "\(m / 1440) d ago"
    }
}
