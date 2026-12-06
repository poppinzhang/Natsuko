package com.poppinzhang.natsuko.model

import androidx.annotation.StringRes
import com.poppinzhang.natsuko.R

enum class RedactionCategory(@param:StringRes val labelRes: Int) {
    SOLID(R.string.redaction_review_category_solid),
    BLUR(R.string.redaction_review_category_blur),
    CUTE(R.string.redaction_review_category_cute),
}
