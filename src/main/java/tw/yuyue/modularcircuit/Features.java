package tw.yuyue.modularcircuit;

import tw.yuyue.modularcircuit.api.FeatureRegistrar;
import tw.yuyue.modularcircuit.calculator.*;
import tw.yuyue.modularcircuit.core.CommandKeys;
import tw.yuyue.modularcircuit.core.CommandWheel;
import tw.yuyue.modularcircuit.visual.Visuals;

final class Features {
    static void register(FeatureRegistrar registrar, CommandKeys commands) {
        registrar.register(new PriorityCalculator());
        Visuals.register(registrar);
        registrar.register(commands);
        registrar.register(new GeneralCalculator());
        registrar.register(new TimingCalculator());
        registrar.register(new ContainerCalculator());
        registrar.register(new SignalEncoder());
        registrar.register(new ComparatorChain());
        var wheel = new CommandWheel(commands);
        commands.setWheelSlots(wheel::slots);
        registrar.register(wheel);
        LogicTools.register(registrar);
        tw.yuyue.modularcircuit.visual.CircuitViews.register(registrar);
        tw.yuyue.modularcircuit.sequence.Sequences.register(registrar);
        registrar.register(new tw.yuyue.modularcircuit.visual.Scope());
    }
}
