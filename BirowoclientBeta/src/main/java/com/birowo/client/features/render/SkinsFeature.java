package com.birowo.client.features.render;

import java.util.Locale;
import java.util.function.BooleanSupplier;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.Item;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.birowo.client.core.config.ConfigValue;
import com.birowo.client.core.config.ConfigValues;
import com.birowo.client.core.feature.Feature;
import com.birowo.client.core.feature.FeatureCategory;

public final class SkinsFeature extends Feature {
	private static final Identifier KNIFE_TEXTURE = Identifier.of("birowo", "textures/misc/knife_base.png");
	private static final float[] REST = new float[16];
	private static final float EASE_OUT_SECONDS = 0.15F;
	private static volatile SkinsFeature active;

	private final MinecraftClient client = MinecraftClient.getInstance();
	private final BooleanSupplier inspectKeyDown;
	private final ConfigValue<KnifeChoice> skin = setting(ConfigValues.ofEnum("skin", KnifeChoice.BUTTERFLY));
	private final ConfigValue<InspectStyle> style = setting(ConfigValues.ofEnum("style", InspectStyle.CLASSIC));
	private final ConfigValue<ItemScope> items = setting(ConfigValues.ofEnum("items", ItemScope.SWORDS));
	private final ConfigValue<Double> speed = setting(ConfigValues.ofDouble("speed", 1.0D, 0.5D, 2.0D, 0.05D));
	private final ConfigValue<Double> knifeSize = setting(ConfigValues.ofDouble("knife_size", 1.0D, 0.5D, 2.0D, 0.05D));
	private final ConfigValue<Boolean> showArm = setting(ConfigValues.ofBoolean("show_arm", true));
	private final ConfigValue<Boolean> deploy = setting(ConfigValues.ofBoolean("deploy", true));
	private final ConfigValue<Boolean> sneakSkips = setting(ConfigValues.ofBoolean("sneak_skips", true));
	private final ConfigValue<Boolean> slashTrail = setting(ConfigValues.ofBoolean("slash_trail", true));
	private final ConfigValue<Double> trailLength = setting(
			ConfigValues.ofDouble("trail_length", 0.14D, 0.05D, 0.35D, 0.01D));
	private final ConfigValue<Boolean> sparkles = setting(ConfigValues.ofBoolean("sparkles", true));

	private boolean wasInspecting;
	private int mode;
	private InspectAnimation.Clip clip;
	private KnifeSkin clipKnife;
	private long startedAt;
	private float seconds;
	private boolean easingOut;
	private long easeStartedAt;
	private float easeFrom;
	private int heldSlot = -1;
	private Item heldItem;
	private Item item;
	private final float[] state = new float[16];
	private final float[] trailSample = new float[KnifeSkin.MAX_STREAKS * 6];
	private final SlashTrail[] trails = { new SlashTrail(), new SlashTrail() };
	private final Matrix4f base = new Matrix4f();
	private final Matrix4f baseInverse = new Matrix4f();
	private final Matrix3f baseNormal = new Matrix3f();
	private boolean baseKnown;

	public SkinsFeature(BooleanSupplier inspectKeyDown) {
		super("skins", "Skins", "Anubis-style first-person knife models and inspect animations (G by default).",
				FeatureCategory.RENDER);
		this.inspectKeyDown = inspectKeyDown;
		skin.format(KnifeChoice::label);
		style.format(InspectStyle::label);
		items.format(ItemScope::label);
		speed.format(value -> String.format(Locale.ROOT, "%.2fx", value));
		knifeSize.format(value -> String.format(Locale.ROOT, "%.2fx", value));
		showArm.visibleWhen(() -> skin.value() != KnifeChoice.NONE);
		knifeSize.visibleWhen(() -> skin.value() != KnifeChoice.NONE);
		deploy.visibleWhen(() -> skin.value() != KnifeChoice.NONE);
		sparkles.visibleWhen(() -> skin.value() != KnifeChoice.NONE);
		trailLength.visibleWhen(slashTrail::value);
	}

	@Override
	protected void onEnable() {
		active = this;
		resetAnimation();
	}

	@Override
	protected void onDisable() {
		if (active == this) {
			active = null;
		}
		resetAnimation();
	}

	@Override
	public void onTick() {
		if (client.player == null) {
			mode = 0;
			heldItem = null;
			return;
		}

		ItemStack held = client.player.getMainHandStack();
		int selected = client.player.getInventory().getSelectedSlot();
		if (selected != heldSlot || held.getItem() != heldItem) {
			heldSlot = selected;
			heldItem = held.getItem();
			KnifeSkin knife = isSword(held) ? KnifeSkin.of(skin.value().label()) : null;
			if (deploy.value() && knife != null) {
				start(2, selected, held, knife);
			} else if (mode != 0 && !easingOut) {
				easeOut();
			}
		} else if (mode != 0 && !easingOut) {
			if (client.player.isUsingItem()) {
				easeOut();
			} else if (loopedProgress(System.nanoTime()) >= 1.0F) {
				mode = 0;
			}
		}
	}

	public static boolean renderFirstPersonItem(ItemStack stack, ItemDisplayContext context,
			MatrixStack matrices, OrderedRenderCommandQueue queue, int light, boolean mainHand) {
		SkinsFeature feature = active;
		return feature != null && feature.enabled()
				&& feature.render(stack, context, matrices, queue, light, mainHand);
	}

	public static boolean shouldRenderCustomArm(ItemStack stack) {
		SkinsFeature feature = active;
		return feature != null && feature.enabled() && feature.showArm.value()
				&& isSword(stack) && KnifeSkin.of(feature.skin.value().label()) != null;
	}

	private boolean render(ItemStack stack, ItemDisplayContext context,
			MatrixStack matrices, OrderedRenderCommandQueue queue, int light, boolean mainHand) {
		if (!context.isFirstPerson() || !inspectable(stack)) {
			return false;
		}

		long now = System.nanoTime();
		boolean inspecting = inspectKeyDown.getAsBoolean() && client.currentScreen == null
				&& client.player != null && !client.player.isSpectator()
				&& !(sneakSkips.value() && client.player.isSneaking());
		if (inspecting && !wasInspecting && !client.player.isUsingItem()) {
			start(1, client.player.getInventory().getSelectedSlot(), stack,
					isSword(stack) ? KnifeSkin.of(skin.value().label()) : null);
		}
		wasInspecting = inspecting;
		captureBase(matrices);

		boolean sword = isSword(stack);
		KnifeSkin knife = sword ? KnifeSkin.of(skin.value().label()) : null;
		float weight = mainHand ? animate(stack, knife, now) : 0.0F;
		float[] at = weight > 0.0F ? state : REST;
		int side = context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND ? -1 : 1;
		KnifeMaterial material = KnifeMaterial.of(stack);
		boolean trailing = mainHand && sword && slashTrail.value() && baseKnown;
		if (mainHand && !trailing) {
			clearTrails();
		}

		if (knife == null) {
			if (weight > 0.0F) {
				InspectAnimation.place(matrices, at, weight, side, 0.07F, 0.2F, 0.07F);
			}
			if (trailing) {
				swordTrail(matrices.peek().getPositionMatrix(), side);
				record(now, 1);
				submitGlow(queue, now, material.glow, 0.0F, null);
			}
			return false;
		}

		FirstPersonArm.Arm arm = showArm.value() ? FirstPersonArm.arm() : null;
		boolean slim = arm != null && arm.slim();
		matrices.push();
		try {
			if (side < 0) {
				matrices.scale(-1.0F, 1.0F, 1.0F);
			}
			knife.draw(matrices, at, weight, slim, knifeSize.value().floatValue(),
					sink(queue, light, material, arm, side), trailing ? trailSample : null);
		} finally {
			matrices.pop();
		}
		if (trailing) {
			record(now, knife.streakCount());
			float flash = sparkles.value() && weight > 0.0F ? knife.sparkle(at, weight) : 0.0F;
			submitGlow(queue, now, material.glow, flash, knife);
		}
		return true;
	}

	private static KnifeSkin.Sink sink(OrderedRenderCommandQueue queue, int light, KnifeMaterial material,
			FirstPersonArm.Arm arm, int side) {
		return new KnifeSkin.Sink() {
			@Override
			public void part(MatrixStack part, KnifeMesh mesh, KnifeMesh.Shine shine) {
				queue.submitCustom(part, RenderLayers.entityCutoutNoCull(KNIFE_TEXTURE),
						(entry, vertices) -> mesh.emit(entry, vertices, material.palette, light, shine));
			}

			@Override
			public void glow(MatrixStack part, KnifeMesh mesh, KnifeMesh.Shine shine) {
				queue.submitCustom(part, RenderLayers.eyes(KNIFE_TEXTURE),
						(entry, vertices) -> mesh.emitGlow(entry, vertices, material.glow, shine));
			}

			@Override
			public void arm(MatrixStack hand, boolean other) {
				if (arm != null && (!other || offHandFree())) {
					arm.draw(hand, side < 0 != other, queue, light);
				}
			}
		};
	}

	private static boolean offHandFree() {
		return MinecraftClient.getInstance().player != null
				&& MinecraftClient.getInstance().player.getOffHandStack().isEmpty();
	}

	private void captureBase(MatrixStack matrices) {
		base.set(matrices.peek().getPositionMatrix());
		base.invert(baseInverse);
		baseNormal.set(matrices.peek().getNormalMatrix());
		baseKnown = true;
	}

	private void swordTrail(Matrix4f pose, int side) {
		Matrix4f transform = new Matrix4f(pose)
				.translate(side * 1.13F / 16.0F, 0.2F, 0.070625F)
				.rotate(new Quaternionf().rotationXYZ(0.0F, (float) (-Math.PI / 2.0D), 0.43633232F))
				.scale(0.68F)
				.translate(-0.5F, -0.5F, -0.5F);
		Vector3f point = transform.transformPosition(0.3125F, 0.3125F, 0.5F, new Vector3f());
		trailSample[0] = point.x;
		trailSample[1] = point.y;
		trailSample[2] = point.z;
		transform.transformPosition(0.96875F, 0.96875F, 0.5F, point);
		trailSample[3] = point.x;
		trailSample[4] = point.y;
		trailSample[5] = point.z;
	}

	private void record(long now, int streakCount) {
		Vector3f point = new Vector3f();
		for (int streak = 0; streak < trails.length; streak++) {
			if (streak >= streakCount) {
				trails[streak].clear();
				continue;
			}
			for (int index = streak * 6; index < streak * 6 + 6; index += 3) {
				baseInverse.transformPosition(trailSample[index], trailSample[index + 1],
						trailSample[index + 2], point);
				trailSample[index] = point.x;
				trailSample[index + 1] = point.y;
				trailSample[index + 2] = point.z;
			}
			trails[streak].add(now, trailSample, streak * 6);
		}
	}

	private void clearTrails() {
		for (SlashTrail trail : trails) {
			trail.clear();
		}
	}

	private void submitGlow(OrderedRenderCommandQueue queue, long now, int glow, float flash,
			KnifeSkin knife) {
		long lifetime = (long) (trailLength.value() * 1.0E9D);
		int streakCount = knife != null ? knife.streakCount() : 1;
		boolean showing = flash > 0.0F;
		for (int streak = 0; streak < streakCount && !showing; streak++) {
			showing = !trails[streak].isEmpty(now, lifetime);
		}
		if (!showing) {
			return;
		}

		float tipX = trailSample[3];
		float tipY = trailSample[4];
		float tipZ = trailSample[5];
		float turn = (float) (now % 6_283_185_307L) / 1.0E9F * 1.5F;
		MatrixStack hand = new MatrixStack();
		hand.peek().getPositionMatrix().set(base);
		hand.peek().getNormalMatrix().set(baseNormal);
		queue.submitCustom(hand, RenderLayers.eyes(KNIFE_TEXTURE), (entry, vertices) -> {
			for (int streak = 0; streak < streakCount; streak++) {
				float strength = knife != null ? knife.streakStrength(streak) : 1.0F;
				trails[streak].emit(entry, vertices, now, lifetime, glow, strength);
			}
			if (flash > 0.0F) {
				SlashTrail.sparkle(entry, vertices, tipX, tipY, tipZ, 0.07F * flash,
						turn, glow, flash);
			}
		});
	}

	private void start(int next, int selected, ItemStack held, KnifeSkin knife) {
		clipKnife = knife;
		clip = next == 2 ? knife.deploy
				: knife != null ? knife.inspect : InspectAnimation.clip(style.value().label());
		mode = next;
		seconds = clip.seconds;
		easingOut = false;
		startedAt = System.nanoTime();
		heldSlot = selected;
		item = held.getItem();
	}

	private void easeOut() {
		long now = System.nanoTime();
		easeFrom = Math.min(progress(now), 1.0F);
		easeStartedAt = now;
		easingOut = true;
	}

	private float progress(long now) {
		return (float) (now - startedAt) / 1.0E9F / (seconds / speed.value().floatValue());
	}

	private float loopedProgress(long now) {
		float value = progress(now);
		if (mode == 1 && clip.loops() && value >= clip.loopExit && inspectKeyDown.getAsBoolean()) {
			float duration = seconds / speed.value().floatValue();
			long cycle = (long) ((clip.loopExit - clip.loopEnter) * duration * 1.0E9F);
			if (cycle > 0L) {
				long over = (long) ((value - clip.loopExit) * duration * 1.0E9F);
				startedAt += (over / cycle + 1L) * cycle;
				return progress(now);
			}
		}
		return value;
	}

	private float animate(ItemStack stack, KnifeSkin knife, long now) {
		if (mode == 0 || item == null || !stack.isOf(item)) {
			return 0.0F;
		}
		if (knife != clipKnife) {
			mode = 0;
			return 0.0F;
		}

		float weight = 1.0F;
		float animationProgress;
		if (easingOut) {
			float t = (float) (now - easeStartedAt) / 1.0E9F / EASE_OUT_SECONDS;
			if (t >= 1.0F) {
				mode = 0;
				return 0.0F;
			}
			animationProgress = easeFrom;
			weight = 1.0F - t * t * (3.0F - 2.0F * t);
		} else {
			animationProgress = loopedProgress(now);
			if (animationProgress >= 1.0F) {
				mode = 0;
				return 0.0F;
			}
		}
		clip.sample(animationProgress, state);
		return weight;
	}

	private boolean inspectable(ItemStack stack) {
		if (stack.isEmpty()) {
			return false;
		}
		if (items.value() == ItemScope.ANY_ITEM) {
			return true;
		}
		if (isSword(stack)) {
			return true;
		}
		return items.value() == ItemScope.WEAPONS
				&& (stack.isIn(ItemTags.AXES) || stack.isIn(ItemTags.SPEARS)
						|| stack.isOf(Items.MACE) || stack.isOf(Items.TRIDENT));
	}

	private static boolean isSword(ItemStack stack) {
		return !stack.isEmpty() && (stack.isIn(ItemTags.SWORDS)
				|| Registries.ITEM.getId(stack.getItem()).getPath().endsWith("_sword"));
	}

	private void resetAnimation() {
		wasInspecting = false;
		mode = 0;
		clip = null;
		clipKnife = null;
		startedAt = 0L;
		easingOut = false;
		heldSlot = -1;
		heldItem = null;
		item = null;
		baseKnown = false;
		clearTrails();
	}

	enum KnifeChoice {
		NONE("None"),
		BUTTERFLY("Butterfly"),
		KARAMBIT("Karambit"),
		KATANA("Katana");

		private final String label;

		KnifeChoice(String label) {
			this.label = label;
		}

		String label() {
			return label;
		}
	}

	private enum InspectStyle {
		CLASSIC("Classic"),
		TWIRL("Twirl");

		private final String label;

		InspectStyle(String label) {
			this.label = label;
		}

		String label() {
			return label;
		}
	}

	private enum ItemScope {
		SWORDS("Swords"),
		WEAPONS("Weapons"),
		ANY_ITEM("Any Item");

		private final String label;

		ItemScope(String label) {
			this.label = label;
		}

		String label() {
			return label;
		}
	}
}
