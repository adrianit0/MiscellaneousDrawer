package dev.cajonsastre.apps.lootboxes;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;
import java.util.random.RandomGenerator;

/** Un azar que da primero las tiradas que le dicen las pruebas y después otras fijas. */
final class ScriptedRandom implements RandomGenerator {

    /** Tiradas de LB-12 que caen en cada rareza. */
    static final int COMMON = 0;
    static final int RARE = 9600;
    static final int LEGENDARY = 9999;

    /** LB-33: lo que da un repetido. */
    static final int ORB = 0;
    static final int BALL = 1;

    private final Deque<Integer> next = new ArrayDeque<>();
    private final Random rest = new Random(7);

    /**
     * Un cofre de Pokémon.
     *
     * @param rolls por cada recompensa, la tirada de rareza y la posición del Pokémon dentro de ella
     */
    void chest(int... rolls) {
        next.add(rolls.length / 2 - 1);
        // LB-32: primero se sortean todas las rarezas y después el Pokémon de cada una.
        for (int start = 0; start < 2; start++) {
            for (int i = start; i < rolls.length; i += 2) {
                next.add(rolls[i]);
            }
        }
    }

    /** Otras tiradas, tal cual. */
    void then(int... rolls) {
        for (int roll : rolls) {
            next.add(roll);
        }
    }

    @Override
    public int nextInt(int bound) {
        if (next.isEmpty()) {
            return rest.nextInt(bound);
        }
        int value = next.poll();
        if (value >= bound) {
            throw new IllegalStateException("La tirada " + value + " no cabe en " + bound);
        }
        return value;
    }

    @Override
    public long nextLong() {
        return rest.nextLong();
    }
}
