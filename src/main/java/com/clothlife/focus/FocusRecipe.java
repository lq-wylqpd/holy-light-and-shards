package com.clothlife.focus;

import com.google.gson.JsonObject;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;

/**
 * Config-aware shapeless crafting recipe wrapper for {@code focus:focus}.
 * Dynamically obeys {@link FocusConfig#isFocusItemEnabled()} immediately without requiring a datapack reload.
 */
public final class FocusRecipe extends ShapelessRecipe {

    public FocusRecipe(ResourceLocation id, String group, CraftingBookCategory category,
                       ItemStack result, NonNullList<Ingredient> ingredients) {
        super(id, group, category, result, ingredients);
    }

    @Override
    public boolean matches(CraftingContainer container, Level level) {
        if (!FocusConfig.isFocusItemEnabled()) {
            return false;
        }
        return super.matches(container, level);
    }

    @Override
    public ItemStack assemble(CraftingContainer container, RegistryAccess registryAccess) {
        if (!FocusConfig.isFocusItemEnabled()) {
            return ItemStack.EMPTY;
        }
        return super.assemble(container, registryAccess);
    }

    @Override
    public boolean isSpecial() {
        return !FocusConfig.isFocusItemEnabled();
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return FocusMod.FOCUS_RECIPE_SERIALIZER.get();
    }

    public static final class Serializer implements RecipeSerializer<FocusRecipe> {
        @Override
        public FocusRecipe fromJson(ResourceLocation id, JsonObject json) {
            ShapelessRecipe base = RecipeSerializer.SHAPELESS_RECIPE.fromJson(id, json);
            return new FocusRecipe(id, base.getGroup(), base.category(),
                    base.getResultItem(RegistryAccess.EMPTY), base.getIngredients());
        }

        @Override
        @Nullable
        public FocusRecipe fromNetwork(ResourceLocation id, FriendlyByteBuf buf) {
            ShapelessRecipe base = RecipeSerializer.SHAPELESS_RECIPE.fromNetwork(id, buf);
            if (base == null) return null;
            return new FocusRecipe(id, base.getGroup(), base.category(),
                    base.getResultItem(RegistryAccess.EMPTY), base.getIngredients());
        }

        @Override
        public void toNetwork(FriendlyByteBuf buf, FocusRecipe recipe) {
            RecipeSerializer.SHAPELESS_RECIPE.toNetwork(buf, recipe);
        }
    }
}
