#include "aura_uac.h"
#include <cstdio>
#include <initializer_list>
using namespace aura::uac;
int main() {
    int fails = 0;
    for (uint32_t pps : {1000u, 8000u})
        for (uint32_t rate : {44100u, 48000u, 88200u, 96000u, 176400u, 192000u, 352800u, 384000u, 768000u}) {
            PacketClock c(rate, pps);
            uint64_t sum = 0;
            for (uint32_t i = 0; i < pps * 10; i++) {
                const uint32_t n = c.next();
                if (n != rate / pps && n != rate / pps + 1) fails++;
                sum += n;
            }
            if (sum != (uint64_t)rate * 10) fails++;
        }
    const uint8_t fs[3] = {0x00, 0x00, 0x0C};          // 48.0 in 10.14
    const uint8_t hs[4] = {0x00, 0x00, 0x06, 0x00};    // 6.0 in 16.16
    if (feedbackQ16(fs, 3) != (48u << 16) || feedbackQ16(hs, 4) != (6u << 16)) fails++;
    PacketClock c(48000, 8000);
    c.feedback((6u << 16) + 655);                       // DAC asks for 6.01 frames
    uint64_t sum = 0;
    for (int i = 0; i < 80000; i++) sum += c.next();
    if (sum < 480790 || sum > 480810) fails++;
    c.feedback(100u << 16);                             // nonsense is ignored
    if (c.next() > 7) fails++;
    printf(fails ? "UAC TESTS FAILED %d\n" : "ALL UAC TESTS PASSED\n", fails);
    return fails ? 1 : 0;
}
