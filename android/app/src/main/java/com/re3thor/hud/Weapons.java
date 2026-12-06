package com.re3thor.hud;

/**
 * Weapon names and their ammo item ids. Ids come from Project RE: Visited's cheat code and the
 * game's own item pictures (ITEMG.PIX is in item-id order: 0x10-0x14 are the Western Custom and
 * the SIGPRO / Beretta / Benelli / mine thrower variants that take enhanced ammo, 0x1C mine
 * thrower rounds, 0x1D rifle clip, 0x1E/0x1F enhanced bullets / shells). Handgun 0x15 confirmed
 * in game; the other pairings follow the pictures.
 */
final class Weapons {
    private Weapons() { }

    static boolean isWeapon(int id) {
        return id >= 0x01 && id <= 0x14;
    }

    static String name(int id) {
        switch (id) {
            case 0x01: return "Knife";
            case 0x02: case 0x03: case 0x0D: case 0x11: case 0x12: return "Handgun";
            case 0x04: case 0x13: return "Shotgun";
            case 0x10: return "Western Custom";
            case 0x05: return "Magnum";
            case 0x06: case 0x07: case 0x08: case 0x09: return "Grenade launcher";
            case 0x0A: return "Rocket launcher";
            case 0x0B: return "Gatling gun";
            case 0x0C: case 0x14: return "Mine thrower";
            case 0x0E: case 0x0F: return "Assault rifle";
            default: return "Weapon";
        }
    }

    /** Ammo item id for a weapon, or -1 when unknown / not applicable. */
    static int ammoFor(int id) {
        switch (id) {
            case 0x02: case 0x03: case 0x0D: return 0x15;
            case 0x05: return 0x16;
            case 0x04: case 0x10: return 0x17;
            case 0x06: return 0x18;
            case 0x07: return 0x19;
            case 0x08: return 0x1A;
            case 0x09: return 0x1B;
            case 0x0C: case 0x14: return 0x1C;
            case 0x0E: case 0x0F: return 0x1D;
            case 0x11: case 0x12: return 0x1E;
            case 0x13: return 0x1F;
            default: return -1;
        }
    }

    /** Knife and the unlimited weapons have no meaningful count. */
    static boolean showsCount(int id) {
        return id != 0x01;
    }
}
