# Brush editor audit

The stock index has 91 presets in 17 groups. BrushCoverageTest verifies the loaded IDs, renders every stock brush over a patterned gradient, validates finite channels during and after drawing, and checks for a pixel change. Erasers use erase mode. A separate pass exercises smudge. PenBrushQaTest compares pressure on the round marker and tilt on the shading pencil and tilt nib.

| Tab | Checks and limitations |
| --- | --- |
| Stroke | The pad varies pressure and tilt. Speed smoothing, the pressure curve floor and the tilt offset are editable. A custom pressure curve can impose additional limits. |
| Head | Legacy rotation follow zero denotes full following. The slider shows the effective value. Fixed rotation remains a separate choice. |
| Paint | Pickup and dilution affect paint mixing. Watercolor simulation has a separate unsupported pickup control. |
| Texture | Hide ineffective sliders when there is no image or a color stamp supplies the grain. |
| Special | Preserve compatibility with legacy color stamp colorization, including an explicit zero. Allow disabling a legacy on-stroke filter flag. Avoid enabling it because it would draw ordinary paint. |

Remaining unsupported features include live fill preview, on-stroke filtering of a brush buffer, watercolor pickup from the layer, double-brush body color and shadow texture, some harmony variants, and patterned or procedural brush fills. The rendering audit covers shipped configurations. It does not enumerate every combination of custom controls or physical pen drivers.
