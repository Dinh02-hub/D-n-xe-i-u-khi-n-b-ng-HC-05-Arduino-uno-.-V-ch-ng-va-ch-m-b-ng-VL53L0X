#pragma once
#include "Arduino.h"
#include <cstring>

struct TestEEPROM {
  byte data[1024];
  unsigned long busySince = 0;
  unsigned writes = 0;

  TestEEPROM() { std::memset(data, 0xff, sizeof(data)); }

  template<class T> void get(int address, T &value) {
    std::memcpy(&value, data + address, sizeof(value));
  }

  bool ready() const { return writes == 0 || micros() - busySince >= 3400; }

  void update(int address, byte value) {
    assert(ready());
    if (data[address] != value) {
      data[address] = value;
      busySince = micros();
      ++writes;
    }
  }
};
static TestEEPROM EEPROM;
inline bool eeprom_is_ready() { return EEPROM.ready(); }
