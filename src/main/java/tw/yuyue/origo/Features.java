package tw.yuyue.origo;

import tw.yuyue.origo.api.FeatureRegistrar;
import tw.yuyue.origo.calculator.*;
import tw.yuyue.origo.core.CommandKeys;
import tw.yuyue.origo.core.CommandWheel;
import tw.yuyue.origo.visual.Visuals;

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
        tw.yuyue.origo.visual.CircuitViews.register(registrar);
        tw.yuyue.origo.sequence.Sequences.register(registrar);
        registrar.register(new tw.yuyue.origo.visual.EventTrace());
        registrar.register(new tw.yuyue.origo.visual.Scope(timing));
        Visuals.registerEnvironment(registrar);
        tw.yuyue.origo.play.Protection.register(registrar);
        tw.yuyue.origo.play.Gear.register(registrar);
        tw.yuyue.origo.play.Movement.register(registrar);
        tw.yuyue.origo.play.Ground.register(registrar);
        tw.yuyue.origo.play.Building.register(registrar);
        tw.yuyue.origo.play.Mining.register(registrar);
        tw.yuyue.origo.play.SiteWork.register(registrar);
        tw.yuyue.origo.play.Routine.register(registrar);
        tw.yuyue.origo.play.Combat.register(registrar);
        tw.yuyue.origo.play.Traverse.register(registrar);
        tw.yuyue.origo.play.Unhindered.register(registrar);
        tw.yuyue.origo.play.Freecam.register(registrar);
        tw.yuyue.origo.play.ClientTimer.register(registrar);
        tw.yuyue.origo.visual.ContainerSearchView.register(registrar);
        tw.yuyue.origo.editor.BlockDataEditor.register(registrar);
        tw.yuyue.origo.editor.EntityDataEditor.register(registrar);
        tw.yuyue.origo.editor.ItemDataEditor.register(registrar);
        tw.yuyue.origo.play.NotePitch.register(registrar);
    }
}
