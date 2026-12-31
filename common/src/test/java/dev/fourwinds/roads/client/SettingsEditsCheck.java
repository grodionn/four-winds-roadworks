package dev.fourwinds.roads.client;

import java.util.List;
import java.util.Map;

/** Round trips between the Places tab, commands, preview and presets, without a running client. */
public final class SettingsEditsCheck {
    private SettingsEditsCheck() {}

    private static void checkDensity() {
        String sheet = "V\t1\nH\tworld\t0\ttest\n"
                + "K\tcrossroadsShare\tWORLD\tBASIC\twhole\t100\t100\t0\t100\t\t0\tnetwork\t\n"
                + "K\textraLinks\tWORLD\tBASIC\twhole\t37\t65\t0\t100\t\t0\tnetwork\t\n"
                + "D\t50,0;100,0;100,65;100,100\t3\n";
        var data = SettingsData.parse(sheet);
        var edits = new SettingsEdits(data);
        assert edits.density() == 0 : "custom settings must not select a preset";
        edits.density(data.standardDensity);
        assert edits.density() == 3 && "65".equals(edits.value("extraLinks")) : "standard density";
        edits.density(0);
        assert edits.density() == 1 && "50".equals(edits.value("crossroadsShare")) : "lower bound";
        edits.density(5);
        assert edits.density() == 4 && "100".equals(edits.value("extraLinks")) : "upper bound";
        var reopened = new SettingsEdits(data);
        reopened.restore(edits.all());
        assert reopened.density() == 4 : "lost density when reopening settings";
    }

    public static void check() {
        checkDensity();
        var sheet = "V\t1\nH\tworld\t0\ttest\n";
        for (String name : List.of("placesWhitelist", "placesAllowed", "placesOff", "placesExtra")) {
            boolean flag = name.equals("placesWhitelist");
            String value = flag ? "false" : "";
            sheet += "K\t" + name + "\tWORLD\tBASIC\t" + (flag ? "flag" : "text") + "\t" + value + "\t" + value
                    + "\t\t\t\t0\tnetwork\t\n";
        }
        var data = SettingsData.parse(sheet);
        var a = new SettingsData.Structure("pack", "pack:inn", List.of("#pack:stops"));
        var b = new SettingsData.Structure("pack", "pack:tower", List.of());
        var edits = new SettingsEdits(data);
        assert !edits.any() && edits.connects(a);
        edits.toggle(a.id());
        assert !edits.connects(a) && edits.connects(b);
        edits.set("placesWhitelist", "true");
        assert !edits.connects(a) && !edits.connects(b);
        edits.toggle("#pack:stops");
        assert edits.connects(a) && !edits.connects(b);
        assert edits.lines()
                .equals(List.of("places off pack:inn", "apply placesWhitelist=true", "places on #pack:stops"));
        var next = new SettingsEdits(data);
        next.restore(edits.all());
        assert next.whitelist() && next.connects(a) && !next.connects(b);
        next.toggle("pack");
        assert next.connects(a) && next.connects(b);
        next.set("placesWhitelist", "false");
        assert !next.connects(a) && next.connects(b);
        next.apply(new SettingsData.Preset("only", false, Map.of("placesWhitelist", "true", "placesAllowed", b.id())));
        assert !next.connects(a) && next.connects(b);
        assert next.all().get("placesAllowed").equals(b.id());
        next.apply(new SettingsData.Preset("normal", true, Map.of()));
        assert !next.whitelist() && next.connects(a) && !next.any();
        checkPattern();
    }

    // Send one command per replacement. Applying a preset without a pattern must preserve these choices.
    private static void checkPattern() {
        String was = "desert/road/sandstone=bricks,all/all/gravel=tuff";
        var data = SettingsData.parse(
                "V\t1\nH\tworld\t0\ttest\nK\troadPattern\tPLACES\tADVANCED\ttext\t" + was + "\t\t\t\t\t0\troads\t\n");
        var edits = new SettingsEdits(data);
        assert !edits.any() && edits.lines().isEmpty();
        edits.set("roadPattern", "desert/road/sandstone=mud_bricks,snowy/paved/stone_bricks=mod:slate/smooth");
        assert edits.lines().equals(List.of("pattern all/all/gravel=", "pattern desert/road/sandstone=mud_bricks",
                "pattern snowy/paved/stone_bricks=mod:slate/smooth")) : edits.lines();
        edits.apply(new SettingsData.Preset("normal", true, Map.of()));
        assert edits.value("roadPattern").startsWith("desert/road/sandstone=mud_bricks");
        // An explicit pattern in the preset replaces the current one.
        var own = new SettingsEdits(data);
        own.apply(new SettingsData.Preset("mine", false, Map.of("roadPattern", "all/paved/andesite=mod:slate")));
        assert own.value("roadPattern").equals("all/paved/andesite=mod:slate") && own.preset() == null;
        var next = new SettingsEdits(data);
        next.restore(edits.all());
        assert next.lines().equals(edits.lines());
    }
}
