import { startSteps } from './steps';

function fakePedometer({ granted = true, available = true } = {}) {
  const remove = jest.fn();
  let push: (steps: number) => void = () => {};
  const pedometer = {
    requestPermissionsAsync: jest.fn().mockResolvedValue({ granted }),
    isAvailableAsync: jest.fn().mockResolvedValue(available),
    watchStepCount: jest.fn((cb: (r: { steps: number }) => void) => {
      push = (steps) => cb({ steps });
      return { remove };
    }),
  };
  return { pedometer: pedometer as unknown as Parameters<typeof startSteps>[0], push: (n: number) => push(n), remove };
}

test('takeReturnsDeltaSinceLastTake', async () => {
  const { pedometer, push } = fakePedometer();
  const steps = await startSteps(pedometer);
  expect(steps.available).toBe(true);
  expect(steps.take()).toBe(0);
  push(5);
  expect(steps.take()).toBe(5);
  expect(steps.take()).toBe(0);
  push(12);
  expect(steps.take()).toBe(7);
});

test('takeNeverNegative', async () => {
  const { pedometer, push } = fakePedometer();
  const steps = await startSteps(pedometer);
  push(10);
  expect(steps.take()).toBe(10);
  push(4); // counter reset
  expect(steps.take()).toBe(0);
  expect(steps.take()).toBe(0);
});

test('refusedPermissionIsUnavailable', async () => {
  const { pedometer } = fakePedometer({ granted: false });
  const steps = await startSteps(pedometer);
  expect(steps.available).toBe(false);
  expect(steps.take()).toBe(0);
});

test('noSensorIsUnavailable', async () => {
  const { pedometer } = fakePedometer({ available: false });
  const steps = await startSteps(pedometer);
  expect(steps.available).toBe(false);
  expect(steps.take()).toBe(0);
});

test('stopRemovesSubscription', async () => {
  const { pedometer, remove } = fakePedometer();
  const steps = await startSteps(pedometer);
  steps.stop();
  expect(remove).toHaveBeenCalledTimes(1);
});
