import SwiftUI

struct BudsEarbudDrawing: View {
    var body: some View {
        ZStack(alignment: .topTrailing) {
            Capsule()
                .fill(.linearGradient(colors: [Color(white: 0.73), Color(white: 0.23)],
                                      startPoint: .leading, endPoint: .trailing))
                .overlay(Capsule().strokeBorder(.white.opacity(0.35), lineWidth: 0.75))
                .frame(width: 15, height: 59)
                .offset(x: -8, y: 16)
            Ellipse()
                .fill(.linearGradient(colors: [Color(white: 0.86), Color(white: 0.42), Color(white: 0.20)],
                                      startPoint: .topLeading, endPoint: .bottomTrailing))
                .frame(width: 37, height: 30)
                .offset(x: -9)
            RoundedRectangle(cornerRadius: 10)
                .fill(.linearGradient(colors: [Color(white: 0.29), Color(white: 0.07)],
                                      startPoint: .top, endPoint: .bottom))
                .overlay(Ellipse().fill(Color(white: 0.12)).frame(width: 9, height: 13), alignment: .trailing)
                .frame(width: 18, height: 21)
                .rotationEffect(.degrees(16))
                .offset(y: 3)
        }
        .frame(width: 46, height: 76, alignment: .topTrailing)
        .shadow(color: .black.opacity(0.32), radius: 7, y: 5)
    }
}

struct BudsCaseDrawing: View {
    var body: some View {
        VStack(spacing: -10) {
            RoundedRectangle(cornerRadius: 16)
                .fill(.linearGradient(colors: [Color(white: 0.51), Color(white: 0.19)],
                                      startPoint: .top, endPoint: .bottom))
                .overlay {
                    RoundedRectangle(cornerRadius: 12).fill(Color(white: 0.14)).padding(5)
                }
                .frame(width: 115, height: 32)
            RoundedRectangle(cornerRadius: 19)
                .fill(.linearGradient(colors: [Color(white: 0.70), Color(white: 0.38), Color(white: 0.21)],
                                      startPoint: .top, endPoint: .bottom))
                .overlay(alignment: .top) {
                    Capsule().fill(.black.opacity(0.42)).frame(width: 104, height: 2).padding(.top, 8)
                }
                .overlay {
                    Circle().fill(.mint.opacity(0.84)).frame(width: 4, height: 4).offset(y: 7)
                }
                .frame(width: 121, height: 42)
                .shadow(color: .black.opacity(0.25), radius: 10, y: 7)
        }
    }
}
