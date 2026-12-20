package tw.yuyue.modularcircuit;

import tw.yuyue.modularcircuit.api.FeatureRegistrar;
import tw.yuyue.modularcircuit.calculator.PriorityCalculator;

final class Features {
    static void register(FeatureRegistrar registrar) {
        registrar.register(new PriorityCalculator());
    }
}
