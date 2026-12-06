# Digital Well-Being & App Balance Score — Mathematical Specification

This document consolidates all mathematical equations, parameters, behavioral modifiers, and Phase 2 device-wide aggregation rules developed for the **Digital Well-Being & App Balance Score** system.

---

## 1. Foundational Curve (Normalized Ricker Function)

The core inverted-U response curve—grounded in the **Digital Goldilocks Hypothesis**—rises from $0$ at $x = 0$ to a peak of $1$ at $x = 1$, and decays back toward $0$ as $x \to \infty$:

$$f(x) = x \cdot e^{1 - x} \quad \text{for } x \ge 0$$

Where $x = \dfrac{t}{T}$ represents the ratio of actual screen time ($t$) to the ideal target time ($T$).

### Alternative Bounded Curve (24-Hour Beta Distribution Variant)
For strict mathematical bounding on $t \in [0, 1440]$ with exact zero at $t = 1440$:

$$\text{Score}(t) = B + (100 - B) \cdot \left(\frac{t}{T}\right)^a \left(\frac{1440 - t}{1440 - T}\right)^b$$

where $\dfrac{a}{a + b} = \dfrac{T}{1440}$.

---

## 2. Phase 1: Per-App Daily Score Equations

### Step 1: Effective Daily Screen Time ($t_{\text{eff},\, d}$)
Accounts for circadian sleep disruption by weighting late-night minutes ($t_{\text{night},\, d}$, e.g., 11:00 PM – 6:00 AM) by $m_{\text{night}} \in [1.5, 2.0]$, clamped at the physical 24-hour ceiling ($1440$ minutes):

$$t_{\text{eff},\, d} = \min\Big(1440,\; t_{\text{day},\, d} + m_{\text{night}} \cdot t_{\text{night},\, d}\Big)$$

---

### Step 2: Non-Cumulative 2-Day Carryover Baseline ($B_d$)
Anchors each day to the neutral resting baseline ($B_0 = 50$) and shifts today's starting baseline strictly based on **yesterday's effective screen time** ($t_{\text{eff},\, d-1}$). Because it recalculates from the fixed $B_0$ every day, multi-day binge spirals are prevented and Day $d-2$ has zero mathematical carryover into Day $d$:

$$B_d = B_0 + \Delta B \cdot \left[ 2 \cdot \left(\frac{t_{\text{eff},\, d-1}}{T}\right) e^{1 - \frac{t_{\text{eff},\, d-1}}{T}} - 1 \right]$$

* **Day 1 Initialization:** $B_1 = B_0 = 50$.
* **Starting Baseline Bounds:** With $B_0 = 50$ and $\Delta B = 15$, $B_d \in [35, 65]$.

*(Alternative Score-Based Carryover Variant)*:
$$B_d = B_0 + \alpha \cdot (S_{d-1} - B_0)$$

---

### Step 3: Category-Adjusted Overuse Steepness ($k_{\text{eff}}$)
Scales the post-peak decay rate using a category diminishing multiplier ($m_{\text{cat}}$):

$$k_{\text{eff}} = k_0 \cdot m_{\text{cat}}$$

* **Social Media:** $m_{\text{cat}} = 2.0\times \implies k_{\text{eff}} = 4.0$ (rapid decay after target $T$)
* **General / Default:** $m_{\text{cat}} = 1.0\times \implies k_{\text{eff}} = 2.0$ (standard decay)
* **Hobbies / Learning:** $m_{\text{cat}} = 0.5\times \implies k_{\text{eff}} = 1.0$ (forgiving decay)

---

### Step 4: Final Per-App Daily Score ($S_{d,i}$)
A closed-form piecewise Ricker curve split smoothly at the app's ideal target peak $T_i$:

$$S_{d,i}(t_{\text{eff},\, d,\, i}) = \begin{cases} B_{d,i} + (100 - B_{d,i}) \cdot \left(\dfrac{t_{\text{eff},\, d,\, i}}{T_i}\right) e^{1 - \frac{t_{\text{eff},\, d,\, i}}{T_i}} & \text{if } 0 \le t_{\text{eff},\, d,\, i} \le T_i \\ F + (100 - F) \cdot \left[ \left(\dfrac{t_{\text{eff},\, d,\, i}}{T_i}\right) e^{1 - \frac{t_{\text{eff},\, d,\, i}}{T_i}} \right]^{k_0 \cdot m_{\text{cat},\, i}} & \text{if } T_i < t_{\text{eff},\, d,\, i} \le 1440 \end{cases}$$

#### Optional Peak Ceiling Drag Modifier ($M_d$)
If a lowered baseline ($B_d < B_0$) should also cap today's maximum achievable score below $100$:

$$M_d = 100 - \gamma \cdot \max(0,\; B_0 - B_d)$$

---

## 3. Phase 2: Device-Wide Overall Score Aggregation

To combine $N$ tracked apps into a single device-wide **Overall Digital Well-Being Score** without allowing unused apps to dilute a severe binge on one app:

### Step 1: Dynamic App Risk & Attention Weight ($w_i$)
Weights each app by its category risk multiplier ($m_{\text{cat},\, i}$) and effective daily attention share (floored at $t_{\min} = 10\text{ min}$):

$$w_i = m_{\text{cat},\, i} \cdot \max\Big(t_{\text{eff},\, d,\, i},\; t_{\min}\Big)$$

### Step 2: Risk-Weighted Blended Device Score ($S_{\text{device},\, d}$)
Blends the weighted average across all $N$ apps with the lowest single-app score using the **Binge Spillover Factor** ($\lambda \in [0.20, 0.35]$, default $\lambda = 0.25$):

$$S_{\text{device},\, d} = (1 - \lambda) \cdot \left( \frac{\sum_{i=1}^{N} w_i \cdot S_{d,i}}{\sum_{i=1}^{N} w_i} \right) + \lambda \cdot \min_{i \in N}(S_{d,i})$$

### Step 3: Global Daily Screen-Time Budget Cap ($S_{\text{final},\, d}$)
Applies a global penalty if combined effective screen time across all tracked apps ($T_{\text{total},\, d} = \sum_{i=1}^{N} t_{\text{eff},\, d,\, i}$) exceeds the healthy daily device budget ($T_{\text{global}}$, e.g., $180\text{ min}$):

$$S_{\text{final},\, d} = S_{\text{device},\, d} \cdot \min\left(1,\; \left(\frac{T_{\text{global}}}{T_{\text{total},\, d}}\right)^{0.5}\right)$$

---

## 4. Summary Reference of Default Constants

| Parameter | Symbol | Default Value | Description |
| :--- | :--- | :--- | :--- |
| **Resting Baseline** | $B_0$ | `50` | Neutral midpoint well-being score |
| **Max Carryover Shift** | $\Delta B$ | `15` | Bounds starting baseline $B_d$ within $[35, 65]$ |
| **Overuse Floor** | $F$ | `20` | Minimum score floor during extreme daily overuse |
| **Base Steepness** | $k_0$ | `2.0` | Baseline post-peak decay exponent |
| **Late-Night Multiplier** | $m_{\text{night}}$ | `1.5` – `2.0` | Weight applied to sleep-window minutes (11 PM – 6 AM) |
| **Category Multiplier** | $m_{\text{cat}}$ | `2.0` / `1.0` / `0.5` | Social Media (`2.0x`), General (`1.0x`), Hobbies (`0.5x`) |
| **Target Peak** | $T_i$ | App-specific (e.g., `60` min) | Ideal daily effective minutes where $S_{d,i} = 100$ |
| **Daily Time Cap** | $T_{\max}$ | `1440` min | Hard 24-hour physical ceiling per day |
| **Minimum App Time Weight** | $t_{\min}$ | `10` min | Minimum attention floor for unused tracked apps |
| **Binge Spillover Factor** | $\lambda$ | `0.25` | Weight given to the worst-performing app on the device |
| **Global Screen Budget** | $T_{\text{global}}$ | `180` min | Total healthy daily screen budget across all apps |

---

*This is for informational purposes only. For medical advice or diagnosis, consult a professional. AI responses may include mistakes.*
