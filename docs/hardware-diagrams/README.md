# Chương 3 – Thiết kế phần cứng Arduino Drive

Arduino Drive dùng Arduino Uno R3, HC-05, VL53L0X, L298N, hai động cơ DC và nguồn phù hợp với động cơ. Danh sách phần cứng nằm trong [README của dự án](../../README.md#L33), cấu hình công cụ chỉ định [Arduino Uno với ATmega328P](../../.vscode/c_cpp_properties.json#L4) và [sketch khởi tạo ba khối firmware](../../xe_dieu_khien.ino#L5). Các bảng dưới đây mô tả thiết kế theo mã và tài liệu của repository. Việc đấu dây trên xe thực tế chưa được kiểm tra.

## Chân tín hiệu đã đối chiếu với firmware

| Thiết bị | Chân thiết bị | Chân Uno R3 | Vai trò | Bằng chứng |
| --- | --- | --- | --- | --- |
| HC-05 | TXD | D4 (RX) | Uno nhận UART | [Config.h, dòng 21](../../include/Config.h#L21), [Bluetooth.cpp, dòng 15](../../src/Bluetooth.cpp#L15), [README, dòng 44](../../README.md#L44) |
| HC-05 | RXD | D5 (TX) | Uno gửi UART. README chỉ định chia áp hoặc chuyển mức phù hợp ở đường này. | [Config.h, dòng 21](../../include/Config.h#L21), [Bluetooth.cpp, dòng 15](../../src/Bluetooth.cpp#L15), [README, dòng 45](../../README.md#L45) |
| L298N | ENA | D3 | PWM kênh trái | [Config.h, dòng 7](../../include/Config.h#L7), [Motor.cpp, dòng 39](../../src/Motor.cpp#L39), [README, dòng 39](../../README.md#L39) |
| L298N | ENB | D6 | PWM kênh phải | [Config.h, dòng 7](../../include/Config.h#L7), [Motor.cpp, dòng 40](../../src/Motor.cpp#L40), [README, dòng 39](../../README.md#L39) |
| L298N | IN1 | D8 | Điều khiển chiều kênh trái | [Config.h, dòng 6](../../include/Config.h#L6), [Motor.cpp, dòng 59](../../src/Motor.cpp#L59), [README, dòng 40](../../README.md#L40) |
| L298N | IN2 | D9 | Điều khiển chiều kênh trái | [Config.h, dòng 6](../../include/Config.h#L6), [Motor.cpp, dòng 59](../../src/Motor.cpp#L59), [README, dòng 40](../../README.md#L40) |
| L298N | IN3 | D10 | Điều khiển chiều kênh phải | [Config.h, dòng 6](../../include/Config.h#L6), [Motor.cpp, dòng 60](../../src/Motor.cpp#L60), [README, dòng 41](../../README.md#L41) |
| L298N | IN4 | D11 | Điều khiển chiều kênh phải | [Config.h, dòng 6](../../include/Config.h#L6), [Motor.cpp, dòng 60](../../src/Motor.cpp#L60), [README, dòng 41](../../README.md#L41) |
| VL53L0X | SDA | A4 | Dữ liệu I²C | [Sensor.cpp, dòng 81](../../src/Sensor.cpp#L81), [README, dòng 46](../../README.md#L46) |
| VL53L0X | SCL | A5 | Xung nhịp I²C | [Sensor.cpp, dòng 81](../../src/Sensor.cpp#L81), [README, dòng 46](../../README.md#L46) |

- **Điện thoại và HC-05.** Ứng dụng Android dùng Bluetooth Classic SPP qua socket RFCOMM. [BluetoothTransport.java, UUID SPP](../../android/app/src/main/java/com/arduinodrive/transport/BluetoothTransport.java#L38), [BluetoothTransport.java, tạo socket](../../android/app/src/main/java/com/arduinodrive/transport/BluetoothTransport.java#L70)
- **SoftwareSerial.** Firmware gọi `SoftwareSerial BT(BT_RX, BT_TX)` theo thứ tự chân nhận rồi chân phát. `BT.begin(38400)` đặt tốc độ UART của Uno là 38 400 baud. `Serial.begin(9600)` dành cho Serial Monitor. [Bluetooth.cpp, dòng 15](../../src/Bluetooth.cpp#L15), [Bluetooth.cpp, dòng 102](../../src/Bluetooth.cpp#L102), [README, dòng 52](../../README.md#L52)
- **PWM và GPIO.** Firmware đặt sáu chân L298N ở chế độ `OUTPUT`. `analogWrite()` điều chỉnh PWM ở ENA/ENB, còn `digitalWrite()` ghi mức logic cho IN1–IN4. Cấu hình để `INVERT_LEFT = false` và `INVERT_RIGHT = true`. README yêu cầu tháo jumper ENA và ENB khi nối PWM. [Motor.cpp, dòng 39](../../src/Motor.cpp#L39), [Motor.cpp, dòng 43](../../src/Motor.cpp#L43), [Motor.cpp, dòng 125](../../src/Motor.cpp#L125), [Config.h, dòng 8](../../include/Config.h#L8), [README, dòng 50](../../README.md#L50)
- **Wire.** `Wire.begin()` dùng bus I²C mặc định của Uno, với SDA ở A4 và SCL ở A5. Firmware gọi `Wire.beginTransmission()` và `Wire.requestFrom()` để đọc thanh ghi, rồi ghép dữ liệu khoảng cách theo milimét. [Sensor.cpp, dòng 17](../../src/Sensor.cpp#L17), [Sensor.cpp, dòng 54](../../src/Sensor.cpp#L54), [Sensor.cpp, dòng 79](../../src/Sensor.cpp#L79)

## Kết nối được tài liệu phần cứng chỉ định

| Kết nối | Cấu hình được ghi | Bằng chứng |
| --- | --- | --- |
| L298N OUT1 và OUT2 | Hai dây động cơ DC trái | [README, dòng 42](../../README.md#L42). Firmware xác nhận nhóm điều khiển kênh trái tại [Motor.cpp, dòng 59](../../src/Motor.cpp#L59). |
| L298N OUT3 và OUT4 | Hai dây động cơ DC phải | [README, dòng 43](../../README.md#L43). Firmware xác nhận nhóm điều khiển kênh phải tại [Motor.cpp, dòng 60](../../src/Motor.cpp#L60). |
| Đầu nguồn động cơ của L298N | Nhận nguồn động cơ | [README, dòng 51](../../README.md#L51) |
| GND của Uno, L298N, HC-05 và VL53L0X | Chung GND với nguồn động cơ | [README, dòng 48](../../README.md#L48) |
| Đầu VCC hoặc VIN của HC-05 và VL53L0X | README yêu cầu nguồn phù hợp với từng module và kiểm tra mức logic I²C của VL53L0X. | [README, dòng 47](../../README.md#L47) |

## Chi tiết cần xác minh trên mẫu xe

- Loại nguồn, điện áp nguồn động cơ, cách cấp nguồn cho Uno và cấu hình jumper bộ ổn áp 5 V của L298N. Tài liệu có nhắc jumper bộ ổn áp nhưng chưa ghi cấu hình thực tế. [README, dòng 50](../../README.md#L50)
- Phiên bản breakout cụ thể, đầu VCC hay VIN đã dùng và đường cấp điện thực tế của HC-05 và VL53L0X. Giá trị điện trở chia áp hoặc loại bộ chuyển mức UART/I²C, điện trở kéo lên I²C và cách đấu các chân phụ như XSHUT/GPIO1 hoặc KEY/STATE cũng chưa được ghi. Firmware dùng bus I²C và UART để trao đổi dữ liệu. [README, dòng 45](../../README.md#L45), [Sensor.cpp, dòng 79](../../src/Sensor.cpp#L79), [Bluetooth.cpp, dòng 15](../../src/Bluetooth.cpp#L15)
- Màu dây, chiều đấu từng dây động cơ và chiều quay thực tế. Cờ đảo chiều trong firmware thể hiện quy ước điều khiển. [Config.h, dòng 8](../../include/Config.h#L8), [VERIFICATION.md, dòng 142](../VERIFICATION.md#L142)

## Tệp sơ đồ

| Sơ đồ | Tệp |
| --- | --- |
| Khối phần cứng | [PlantUML cho VPasCode](hardware-block.puml) · [SVG dàn trang](hardware-block.svg) |
| Arduino Uno R3 và HC-05 | [SVG](uno-hc05.svg) |
| Arduino Uno R3 và L298N | [SVG](uno-l298n.svg) |
| Arduino Uno R3 và VL53L0X | [SVG](uno-vl53l0x.svg) |
| L298N và hai động cơ DC | [SVG](l298n-motors.svg) |
| Đường cấp nguồn động cơ và GND chung | [SVG](power-gnd.svg) |

Các SVG là mã nguồn vector UTF-8 có thể sửa trực tiếp. Mỗi hình đặt sẵn chiều rộng 155 mm để chèn vào Word khổ A4. Để chỉnh sơ đồ khối bằng VPasCode, mở tệp `hardware-block.puml` dưới dạng UTF-8 và dán mã vào trình soạn thảo PlantUML.
