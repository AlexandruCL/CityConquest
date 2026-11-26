import { Pedometer } from 'expo-sensors';

export type Steps = { available: boolean; take(): number; stop(): void };

const OFF: Steps = { available: false, take: () => 0, stop: () => {} };

export async function startSteps(pedometer: typeof Pedometer = Pedometer): Promise<Steps> {
  try {
    const perm = await pedometer.requestPermissionsAsync();
    if (!perm.granted || !(await pedometer.isAvailableAsync())) return OFF;
    let total = 0;
    let taken = 0;
    const sub = pedometer.watchStepCount((r) => {
      total = r.steps;
    });
    return {
      available: true,
      take() {
        const d = Math.max(0, total - taken);
        taken = Math.max(taken, total);
        return d;
      },
      stop: () => sub.remove(),
    };
  } catch {
    return OFF;
  }
}
