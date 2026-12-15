package com.notebringer.app.data.local.converter

import androidx.room.TypeConverter
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme

/** Persists enums by name (never ordinal) with safe fallbacks for forward compatibility. */
class NotebringerTypeConverters {

    @TypeConverter fun fromPageMode(value: PageMode): String = value.name
    @TypeConverter fun toPageMode(value: String): PageMode = decodeEnum(value, PageMode.PAGED)

    @TypeConverter fun fromPageSize(value: PageSize): String = value.name
    @TypeConverter fun toPageSize(value: String): PageSize = decodeEnum(value, PageSize.A4)

    @TypeConverter fun fromPaperTemplate(value: PaperTemplate?): String? = value?.name
    @TypeConverter fun toPaperTemplate(value: String?): PaperTemplate? =
        value?.let { decodeEnum(it, PaperTemplate.BLANK) }

    @TypeConverter fun fromPaperTheme(value: PaperTheme?): String? = value?.name
    @TypeConverter fun toPaperTheme(value: String?): PaperTheme? =
        value?.let { decodeEnum(it, PaperTheme.SYSTEM) }

    @TypeConverter fun fromContentBlockType(value: ContentBlockType): String = value.name
    @TypeConverter fun toContentBlockType(value: String): ContentBlockType =
        decodeEnum(value, ContentBlockType.TEXT_BOX)

    @TypeConverter fun fromBlockPlacement(value: BlockPlacement): String = value.name
    @TypeConverter fun toBlockPlacement(value: String): BlockPlacement =
        decodeEnum(value, BlockPlacement.FLOATING)

    @TypeConverter fun fromAttributeType(value: AttributeType): String = value.name
    @TypeConverter fun toAttributeType(value: String): AttributeType =
        decodeEnum(value, AttributeType.LABEL)

    private inline fun <reified T : Enum<T>> decodeEnum(raw: String, fallback: T): T =
        runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
}
