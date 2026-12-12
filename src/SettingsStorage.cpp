#include "../include/Config.h"
#include <EEPROM.h>
#include <string.h>

Settings settings;

namespace SettingsStorage
{
    namespace
    {
        constexpr byte FORMAT_VERSION = 1, COMMITTED = 0xA5;
        constexpr unsigned long SAVE_DELAY_MS = 1000;

        struct Record
        {
            byte marker, version, sequence;
            byte avoidance, speed, distance, interval, zone, brake, light;
            byte checksum;
        };
        static_assert(sizeof(Record) == 11, "EEPROM layout must stay byte-packed");

        Record saved, writing;
        byte savedSlot, step;
        bool haveSaved, pending, saving;
        unsigned long lastChange;

        Record snapshot(byte sequence)
        {
            return {COMMITTED, FORMAT_VERSION, sequence, settings.avoidanceEnabled, settings.speedPercent,
                    settings.stopDistanceCm, settings.sensorIntervalMs, settings.slowdownZoneCm,
                    settings.brakeMs, settings.lightEnabled, 0};
        }

        bool sameValues(const Record &a, const Record &b)
        {
            return memcmp(&a.avoidance, &b.avoidance, 7) == 0;
        }

        byte crc(const Record &record)
        {
            const byte *data = reinterpret_cast<const byte *>(&record);
            byte result = 0;
            for (byte i = 1; i < sizeof(Record) - 1; ++i)
            {
                result ^= data[i];
                for (byte bit = 0; bit < 8; ++bit)
                {
                    result = result & 0x80 ? (result << 1) ^ 0x07 : result << 1;
                }
            }
            return result;
        }

        bool valid(const Record &record)
        {
            return record.marker == COMMITTED && record.version == FORMAT_VERSION &&
                   record.avoidance <= 1 && record.speed <= 100 &&
                   record.distance >= MIN_STOP_DISTANCE_CM && record.distance <= MAX_STOP_DISTANCE_CM &&
                   record.interval >= MIN_SENSOR_INTERVAL_MS && record.interval <= MAX_SENSOR_INTERVAL_MS &&
                   record.distance + record.zone <= MAX_SENSOR_DISTANCE_CM &&
                   record.brake >= MIN_BRAKE_MS && record.brake <= MAX_BRAKE_MS &&
                   record.light <= 1 && record.checksum == crc(record);
        }
    }

    void begin()
    {
        settings = Settings{};
        saved = snapshot(0);
        savedSlot = 1;
        haveSaved = pending = saving = false;
        for (byte slot = 0; slot < 2; ++slot)
        {
            Record record;
            EEPROM.get(slot * sizeof(Record), record);
            byte difference = record.sequence - saved.sequence;
            if (valid(record) && (!haveSaved || (difference && difference < 128)))
            {
                saved = record;
                savedSlot = slot;
                haveSaved = true;
            }
        }
        settings.avoidanceEnabled = saved.avoidance;
        settings.speedPercent = saved.speed;
        settings.stopDistanceCm = saved.distance;
        settings.sensorIntervalMs = saved.interval;
        settings.slowdownZoneCm = saved.zone;
        settings.brakeMs = saved.brake;
        settings.lightEnabled = saved.light;
    }

    void changed()
    {
        lastChange = millis();
        pending = !sameValues(snapshot(0), saved);
    }

    void service()
    {
        if (!eeprom_is_ready())
        {
            return;
        }
        if (!saving)
        {
            if (!pending || millis() - lastChange < SAVE_DELAY_MS)
            {
                return;
            }
            writing = snapshot(saved.sequence + 1);
            writing.checksum = crc(writing);
            saving = true;
            step = 0;
        }

        // Keep the previous slot valid. Invalidate the target before writing and commit it last.
        // Readiness above keeps update() from waiting on an earlier EEPROM write.
        int address = (1 - savedSlot) * sizeof(Record);
        if (step == 0)
        {
            EEPROM.update(address, 0);
        }
        else if (step < sizeof(Record))
        {
            EEPROM.update(address + step, reinterpret_cast<const byte *>(&writing)[step]);
        }
        else if (step == sizeof(Record))
        {
            EEPROM.update(address, COMMITTED);
        }
        else
        {
            savedSlot = 1 - savedSlot;
            saved = writing;
            haveSaved = true;
            saving = false;
            pending = !sameValues(snapshot(0), saved);
            return;
        }
        ++step;
    }

    char status()
    {
        return saving || pending ? 'P' : haveSaved ? 'S' : 'D';
    }
}
