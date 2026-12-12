# LRB Verified References

All references below were opened and verified during the research phase and are
carried in the paper's References section (`tools/make_paper.py`, R1–R47).
Standards documents and API pages were read individually; DOIs are given where
the venue provides them.

## Standards & specifications

- **R1/R3/R4.** Bluetooth SIG, *Core Specification 6.1* (2025-04-29), Low-Energy
  controller — link layer & physical layer. Key verified facts: receiver
  sensitivity floors −70 dBm (LE 1M/2M), −75 dBm (Coded S=2), −82 dBm (Coded S=8)
  → **+12 dB link-budget advantage for S=8**; S=2 minimum packet 462 µs; air-time
  structure (Vol 6 Part B), packet range 462–17040 µs.
  https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Core-61/out/en/low-energy-controller/link-layer-specification.html
- **R2.** TI SimpleLink BLE5 stack user guide — LE Coded PHY.
  https://software-dl.ti.com/lprf/simplelink_cc26x2_latest/docs/ble5stack/ble_user_guide/html/ble-stack-5.x/phy-coded.html
- **R7.** Bluetooth SIG, *Exploring Bluetooth 5 — Going the Distance*.
  https://www.bluetooth.com/blog/exploring-bluetooth-5-going-the-distance
- **R40.** ITU-R P.526 (Fresnel zones) & P.530 (60 % clearance).
  https://www.itu.int/rec/R-REC-P.526/en
- **R22.** 3GPP Release 17 overview (NTN / satellite messaging context).
  https://www.3gpp.org/specifications-technologies/releases/release-17
- **R24.** Cospas-Sarsat programme. https://www.cospas-sarsat.int/en/

## Android platform documentation (pages opened individually)

- **R5.** `AdvertisingSetParameters`, `BluetoothLeAdvertiser`, `ScanSettings`,
  `ScanResult`, `BluetoothLeScanner` — interval in 0.625 ms units (min 160 =
  100 ms), `setPrimaryPhy/setSecondaryPhy(PHY_LE_CODED)`,
  `isLeExtendedAdvertisingSupported()` / `isLeCodedPhySupported()`,
  `setLegacy(false)` + `setPhy(PHY_LE_ALL_SUPPORTED)`,
  `ScanResult.getPrimaryPhy()`.
  https://developer.android.com/reference/android/bluetooth/le/
- **R11.** source.android.com — BLE advertising support behaviour.
  https://source.android.com/docs/core/connect/bluetooth/ble_advertising
- **R17/R46.** `BatteryManager` (`BATTERY_PROPERTY_CHARGE_COUNTER`,
  `CURRENT_NOW`; unit/sign caveats), `PowerManager` thermal status, FGS types.
  https://developer.android.com/reference/android/os/BatteryManager
- **R16.** Android Emergency Location Service. https://developers.google.com/android/els

## Windows platform documentation

- **R6.** Microsoft Learn — `BluetoothLEAdvertisementWatcher/Publisher`,
  `UseCodedPhy` (Win11 24H2, build 26100), `BluetoothSignalStrengthFilter`.
  https://learn.microsoft.com/en-us/uwp/api/windows.devices.bluetooth.advertisement
- **R47.** BlueZ `org.bluez.LEAdvertisingManager1` (`SupportedSecondaryChannels`
  incl. `Coded`) — Linux comparison point.
  https://man.archlinux.org/man/org.bluez.LEAdvertisingManager.5.en

## Peer-reviewed literature

- **R8.** Heinrich, Stute, Kornhuber, Hollick — *Who Can Find My Devices?*
  PoPETs 2021(3):227–245. DOI [10.2478/popets-2021-0045](https://doi.org/10.2478/popets-2021-0045)
  (Apple Find My: one legacy 28-byte-key advertisement ≈ every 2 s)
- **R26.** Spörk, Boano, Römer — *Performance and Trade-offs of the New PHY
  Modes of BLE 5*. DOI [10.1145/3331052.3332471](https://doi.org/10.1145/3331052.3332471)
- **R27.** Karvonen et al. — *Experimental Performance Evaluation of BLE 4 vs
  BLE 5*, BodyNets 2017. DOI [10.1007/978-3-030-02819-0_18](https://doi.org/10.1007/978-3-030-02819-0_18)
  (>2× outdoor range for coded PHY)
- **R28.** Sheikh et al. — *Adaptive Physical Layer Selection for Bluetooth 5*,
  WCMC 2021. DOI [10.1155/2021/8842919](https://doi.org/10.1155/2021/8842919)
- **R29.** Ramirez et al. — *A Practice of BLE RSSI Measurement for Indoor
  Positioning*, Sensors 21(15):5181. DOI [10.3390/s21155181](https://doi.org/10.3390/s21155181)
- **R30.** Etzlinger et al. — *Distance Estimation for BLE-based Contact
  Tracing*. arXiv:2101.09075
- **R31.** Tang et al. — *Near-Ground Propagation Models under Different
  Terrains*, Sensors 19(8):1901. DOI [10.3390/s19081901](https://doi.org/10.3390/s19081901)
- **R32.** Kotz, Newport, Elliott — *The Mistaken Axioms of Wireless-Network
  Research*, Dartmouth TR2003-467
- **R33.** El Khaled, Ajib, Mcheick — *Log Distance Path Loss Model:
  Application and Improvement*, IEEE Access 2022.
  DOI [10.1109/ACCESS.2022.3166895](https://doi.org/10.1109/ACCESS.2022.3166895)
- **R34.** Baazaoui et al. — *Modeling of Packet Error Rate Distribution…*,
  Sensors 23(5):2394. DOI [10.3390/s23052394](https://doi.org/10.3390/s23052394) (PRR = 1 − PER)
- **R35.** Zhao, Govindan — *Understanding Packet Delivery Performance*,
  SenSys 2003. DOI [10.1145/958491.958493](https://doi.org/10.1145/958491.958493)
- **R36.** Wilson — *Probable Inference, the Law of Succession, and Statistical
  Inference*, JASA 22(158):209–212, 1927.
  DOI [10.1080/01621459.1927.10502953](https://doi.org/10.1080/01621459.1927.10502953)
  (the Wilson interval used for every PRR in this project)
- **R38/R39.** Luomala, Hakala (FedCSIS 2015) & Guidara et al. (Procedia CS 2018)
  — temperature/humidity effects on outdoor RSSI.

## Instrumentation & silicon

- **R9.** Fanstel BT840/BT840F specifications (nRF52840 sensitivities
  −96/−99/−103 dBm @ 1M/S=2/S=8; measured link budgets 129 dB vs 137 dB).
  https://fanstel.squarespace.com/s/BT840F_BT840N-Product-Specifications-rfsb.pdf
- **R10.** Hubble Network transmission guidance.
  https://hubble.com/docs/network/satellite/transmission-guidance
- **R12.** Nordic Semiconductor — nRF Sniffer for Bluetooth LE.
  https://www.nordicsemi.com/Products/Development-tools/nRF-Sniffer-for-Bluetooth-LE
- **R13.** NCC Group — Sniffle (BT5 PHYs incl. coded, extended advertising).
  https://github.com/nccgroup/Sniffle
- **R43.** Bokhari et al. — *Validation of Internal Meters of Mobile Android
  Devices*. arXiv:1701.07095
- **R44.** Monsoon Solutions HVPM. https://www.msoon.com/high-voltage-power-monitor
- **R37.** UNAVCO RTK survey knowledge base. https://kb.unavco.org/kb/doc-617.html

## Ecosystem context (Find-My-class networks)

- **R14/R15/R19/R20.** Google Find My Device / Find Hub network announcements,
  participation, security & privacy protections.
- **R21.** Google Fast Pair provider specification.
- **R23.** Apple Newsroom — Emergency SOS via satellite (iPhone 14).
- **R25.** Garmin satellite communicators.
- **R45.** Offline Protocol — BLE range explainers (context from the original
  research conversation, preserved in [ORIGIN_IDEA.md](ORIGIN_IDEA.md)).
