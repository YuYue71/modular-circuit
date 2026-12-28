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
        var timing = new TimingCalculator();
        var chain = new ComparatorChain();
        var encoder = new SignalEncoder(chain);
        registrar.register(timing);
        registrar.register(new ContainerCalculator(encoder));
        registrar.register(new PearlCalculator());
        registrar.register(encoder);
        registrar.register(chain);
        var wheel = new CommandWheel(commands);
        commands.setWheelSlots(wheel::slots);
        registrar.register(wheel);
        LogicTools.register(registrar);
        tw.yuyue.modularcircuit.visual.CircuitViews.register(registrar);
        tw.yuyue.modularcircuit.sequence.Sequences.register(registrar);
        registrar.register(new tw.yuyue.modularcircuit.visual.EventTrace());
        registrar.register(new tw.yuyue.modularcircuit.visual.Scope(timing));
        Visuals.registerEnvironment(registrar);
        tw.yuyue.modularcircuit.play.Protection.register(registrar);
        tw.yuyue.modularcircuit.play.Gear.register(registrar);
        tw.yuyue.modularcircuit.play.Movement.register(registrar);
        tw.yuyue.modularcircuit.play.Ground.register(registrar);
        tw.yuyue.modularcircuit.play.Building.register(registrar);
        tw.yuyue.modularcircuit.play.Mining.register(registrar);
        tw.yuyue.modularcircuit.play.SiteWork.register(registrar);
        tw.yuyue.modularcircuit.play.Routine.register(registrar);
        tw.yuyue.modularcircuit.play.Combat.register(registrar);
        tw.yuyue.modularcircuit.play.Traverse.register(registrar);
        tw.yuyue.modularcircuit.play.Unhindered.register(registrar);
        tw.yuyue.modularcircuit.play.Freecam.register(registrar);
        tw.yuyue.modularcircuit.play.ClientTimer.register(registrar);
        tw.yuyue.modularcircuit.visual.ContainerSearchView.register(registrar);
        tw.yuyue.modularcircuit.editor.BlockDataEditor.register(registrar);
        tw.yuyue.modularcircuit.editor.EntityDataEditor.register(registrar);
        tw.yuyue.modularcircuit.editor.ItemDataEditor.register(registrar);
        tw.yuyue.modularcircuit.play.NotePitch.register(registrar);
    }
}
